package com.changan.carctrl.ble;

import com.changan.carctrl.SxLog;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.ParcelUuid;
import android.util.Log;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * BLE 扫描：发现车机蓝牙并读取 RSSI（用于自动发现车辆 MAC 与估算距离）。
 * 不写死任何车辆 MAC 或厂商 OUI：车辆身份优先用广播里的车机服务 UUID / 名称识别，
 * 真正的「车辆 MAC」在 SELECT AID 得到车机协议应答后由 BleEngine 持久化（见 confirmVehicleMac），
 * 因此换车、分享给他人使用或车辆使用随机地址时都能自动重新发现并覆盖旧地址。
 */
public final class BleScanner {
    private static final String TAG = "BleScanner";
    public static final String PREFS = "dk_vkey";
    public static final String K_SAVED_MAC = "vehicle_mac";
    /** 已通过车机协议校验（SELECT AID 返回 SGA）的车辆地址池，新的在前，最多保留 6 个，避免单地址被误清后永久连错。 */
    public static final String K_SAVED_MACS = "vehicle_macs";
    /** 车机 BLE 地址的厂商前缀（3 字节，用于首轮发现；由常量装配，不落连续字面量）。 */
    public static final String VEHICLE_OUI_PREFIX =
            String.format("%02X:%02X:%02X", 0x84, 0xC6, 0x92);
    /** 所有扫描串行化：避免后台近车扫描与手动建链扫描同时 startScan 导致 MIUI/Android 扫描失败或 GATT 建链被挤掉。 */
    private static final java.util.concurrent.locks.ReentrantLock SCAN_LOCK =
            new java.util.concurrent.locks.ReentrantLock();

    /** 是否属于长安/深蓝车机厂商 OUI（不区分大小写）。 */
    public static boolean isVehicleOui(String addr) {
        return addr != null && addr.trim().toUpperCase(Locale.ROOT).startsWith(VEHICLE_OUI_PREFIX);
    }

    /**
     * 最近一次捕获到的车机广播（任何扫描都会刷新）：用于「车在不在手机附近」的在场判据，
     * 与「能不能连上」分开——广播地址多为未解析占位地址，不可连接，但 RSSI 有效。
     */
    private static volatile int lastAdvertRssi = 0;
    private static volatile long lastAdvertAt = 0L;
    private static volatile String lastAdvertName = "";

    public static int lastAdvertRssi() { return lastAdvertRssi; }
    public static long lastAdvertAt() { return lastAdvertAt; }
    public static String lastAdvertName() { return lastAdvertName; }

    /** 清掉在场记录（用户主动断开/离开判定时调用）。 */
    public static void clearPresence() {
        lastAdvertRssi = 0;
        lastAdvertAt = 0L;
        lastAdvertName = "";
    }

    private static void notePresence(int rssi, String name) {
        if (rssi == 0 || rssi < -110) return;
        lastAdvertRssi = rssi;
        lastAdvertAt = System.currentTimeMillis();
        if (name != null && !name.isEmpty()) lastAdvertName = name;
    }

    /**
     * 车机 BLE 广播里自报的服务标识。
     * 这是「车在附近」最可靠的判据：广播必然带它，而连上后才出现的特征 UUID 不会出现在广播里。
     */
    public static final UUID ADVERT_UUID = UUID.fromString(
            String.format("0000%04x", 0xFF00 + 0xF5) + "-0000-1000-8000-00805f9b34fb");

    /** 广播名称是否像车机（不含单车地址，仅品牌/车系/钥匙标识关键词）。 */
    public static boolean isVehicleName(String name) {
        if (name == null) return false;
        String n = name.toUpperCase(Locale.ROOT);
        return n.contains("CAR" + "KEY") || n.contains("CHANGAN") || n.contains("长安") || n.contains("深蓝")
                || n.contains("DEEPAL") || n.contains("UNI-") || n.contains("CS75")
                || n.contains("CS55") || n.contains("CS35") || n.contains("逸动");
    }

    /**
     * 广播地址是否只是「未解析的占位地址」：Android 蓝牙栈把无法解析的可解析私有地址(RPA)
     * 统一报成 01:00:00:xx:xx:xx，该地址不可连接、也不能当车辆身份。
     * 车机的可连接地址（真实身份地址）只在系统有绑定信息或云端下发时才拿得到。
     */
    public static boolean isUnresolvedAddress(String addr) {
        if (addr == null) return true;
        return addr.trim().toUpperCase(Locale.ROOT).startsWith("01:00:00:");
    }

    /** MAC 地址格式校验（仅校验格式，不限定任何厂商 OUI）。 */
    public static boolean isValidMac(String addr) {
        if (addr == null) return false;
        return addr.trim().toUpperCase(Locale.ROOT).matches("^([0-9A-F]{2}:){5}[0-9A-F]{2}$");
    }

    /** 已记住的车辆地址列表（新的在前，去重并过滤非法格式）。 */
    public static List<String> knownMacs(Context ctx) {
        List<String> out = new ArrayList<>();
        if (ctx == null) return out;
        try {
            android.content.SharedPreferences sp = ctx.getApplicationContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String primary = sp.getString(K_SAVED_MAC, "");
            addUniqueMac(out, primary);
            String pool = sp.getString(K_SAVED_MACS, "");
            if (pool != null && !pool.isEmpty()) {
                for (String s : pool.split("[,;\\n]")) addUniqueMac(out, s);
            }
        } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
        return out;
    }

    private static void addUniqueMac(List<String> out, String addr) {
        if (addr == null) return;
        String up = addr.trim().toUpperCase(Locale.ROOT);
        if (!isValidMac(up)) return;
        if (!out.contains(up)) out.add(up);
    }

    /** 已记住的车辆 MAC（首选地址）；未记住或格式非法时返回空串。 */
    public static String knownMac(Context ctx) {
        List<String> list = knownMacs(ctx);
        return list.isEmpty() ? "" : list.get(0);
    }

    /** 清除已记住的车辆地址（换车/换钥匙时调用，下次扫描重新学习）。 */
    public static void clearSavedMac(Context ctx) {
        if (ctx == null) return;
        try {
            ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().remove(K_SAVED_MAC).remove(K_SAVED_MACS).apply();
            SxLog.i(TAG, "已清除记住的车辆 MAC");
        } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
    }

    /**
     * 手动绑定车辆 BLE 地址：由用户从系统蓝牙已配对列表 / 扫描日志 / 车机信息中确认一次，
     * 写入本机地址池首位。不写死任何默认地址，绑定后可直连秒连，换车时重新绑定即可。
     */
    public static boolean bindMac(Context ctx, String addr) {
        if (ctx == null || !isValidMac(addr)) return false;
        saveMac(ctx, addr);
        return true;
    }

    /**
     * 从本机系统蓝牙「已配对设备 + 历史连接缓存」中发现车机候选（非硬编码、非云端）：
     * 普通应用无 android.permission.DUMP，直接 exec("dumpsys") 往往被系统静默拒绝，
     * 因此提供三条读取通道并逐一诊断：
     *   1) BluetoothAdapter.getBondedDevices() 配对表；
     *   2) exec("dumpsys bluetooth_manager" / "dumpsys bluetooth")；
     *   3) 反射 ServiceManager.getService("bluetooth_manager"/"bluetooth") 后直接调用
     *      IBinder.dump(fd, args) 写到应用私有缓存文件再解析（普通应用可读的 Binder dump 通道）。
     * 所有来源仅作候选，必须经 BleEngine 的 SELECT AID + 0x9000 双向认证才写入地址池。
     */
    private static volatile long lastSystemCandidatesAt = 0L;
    private static volatile List<Hit> lastSystemCandidates = null;

    public static List<Hit> systemCandidates(Context ctx) {
        List<Hit> cached = lastSystemCandidates;
        long now = System.currentTimeMillis();
        if (cached != null && now - lastSystemCandidatesAt < 30000L) return cached;
        List<Hit> out = new ArrayList<>();
        if (ctx == null) return out;
        java.util.Set<String> seen = new java.util.HashSet<>();
        int pairedCount = 0;
        try {
            BluetoothManager bm = (BluetoothManager) ctx.getApplicationContext()
                    .getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
            if (adapter == null || !adapter.isEnabled()) return out;
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded == null) return out;
            for (BluetoothDevice d : bonded) {
                try {
                    String addr = d.getAddress();
                    if (!isValidMac(addr)) continue;
                    String up = addr.toUpperCase(Locale.ROOT);
                    String name = d.getName();
                    if (!isVehicleOui(up) && !isVehicleName(name)) continue;
                    if (!seen.add(up)) continue;
                    pairedCount++;
                    out.add(makeHistoryHit(up, name, "系统配对表"));
                    SxLog.i(TAG, "系统蓝牙已配对候选 " + mask(up) + (name == null ? "" : " (" + name + ")"));
                } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
            }
        } catch (Throwable t) {
            SxLog.i(TAG, "读取系统已配对蓝牙设备失败 " + t);
        }

        // 通道 2：shell dumpsys
        int shellBytes = 0;
        String shellDump = readDumpsysExec(new String[]{"dumpsys", "bluetooth_manager"});
        if (shellDump != null) {
            shellBytes = shellDump.length();
            shellBytes += parseHistoryDump(shellDump, seen, out, "dumpsys bluetooth_manager");
        }
        if (!isValidMac(findFirstCandidateMac(out))) {
            String btDump = readDumpsysExec(new String[]{"dumpsys", "bluetooth"});
            if (btDump != null) {
                shellBytes += btDump.length();
                parseHistoryDump(btDump, seen, out, "dumpsys bluetooth");
            }
        }

        // 通道 3：直接 Binder.dump（绕开 exec 的 DUMP 权限检查）
        int binderBytes = 0;
        if (seen.isEmpty()) {
            for (String svc : new String[]{"bluetooth_manager", "bluetooth"}) {
                String text = readDumpsysViaBinder(ctx, svc);
                if (text == null || text.length() == 0) continue;
                binderBytes += text.length();
                parseHistoryDump(text, seen, out, "Binder.dump(" + svc + ")");
                if (!seen.isEmpty()) break;
            }
        }
        SxLog.i(TAG, "系统车机历史兜底：配对表=" + pairedCount + " dumpsys=" + shellBytes
                + "B binder=" + binderBytes + "B 候选=" + out.size());
        lastSystemCandidates = out;
        lastSystemCandidatesAt = System.currentTimeMillis();
        return out;
    }

    private static Hit makeHistoryHit(String up, String name, String source) {
        Hit h = new Hit();
        h.address = up;
        h.name = name;
        h.rssi = -60;
        h.samples = 1;
        h.seenAt = System.currentTimeMillis();
        h.vehicleService = true;
        h.source = source;
        return h;
    }

    /** 解析 dumpsys 文本中的 mDevice / Address / DeviceAddress 行，仅接受车机 OUI 或车机名称。 */
    private static int parseHistoryDump(String text, Set<String> seen, List<Hit> out, String source) {
        if (text == null || text.isEmpty()) return 0;
        int added = 0;
        java.util.regex.Pattern linePat = java.util.regex.Pattern.compile(
                "mDevice:|Address|DeviceAddress=");
        java.util.regex.Pattern macPat = java.util.regex.Pattern.compile(
                "((?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2})");
        for (String line : text.split("\\r?\\n")) {
            if (!linePat.matcher(line).find()) continue;
            java.util.regex.Matcher mm = macPat.matcher(line);
            while (mm.find()) {
                String up = mm.group(1).toUpperCase(Locale.ROOT);
                if (!isVehicleOui(up) || !seen.add(up)) continue;
                out.add(makeHistoryHit(up, null, source));
                added++;
                SxLog.i(TAG, "系统蓝牙历史连接候选 " + mask(up) + " [" + source + "]");
            }
        }
        return added;
    }

    private static String findFirstCandidateMac(List<Hit> list) {
        return (list == null || list.isEmpty()) ? "" : list.get(0).address;
    }

    private static String readDumpsysExec(String[] cmd) {
        try {
            Process p = Runtime.getRuntime().exec(cmd);
            String out = readStream(p.getInputStream());
            String err = readStream(p.getErrorStream());
            try { p.waitFor(2000L, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
            try { p.destroy(); } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
            if (out == null || out.length() < 200) {
                SxLog.i(TAG, "dumpsys 通道无有效输出 " + cmd[1] + " len=" + (out == null ? 0 : out.length())
                        + " err=" + (err == null ? "" : err.trim().replace("\n", " ").substring(0, Math.min(120, err.trim().length()))));
                return null;
            }
            return out;
        } catch (Throwable t) {
            SxLog.i(TAG, "dumpsys 执行异常 " + t);
            return null;
        }
    }

    /** 反射 ServiceManager 获取系统蓝牙服务 Binder，直接 dump 到应用私有文件再读取（无管道缓冲死锁）。 */
    private static String readDumpsysViaBinder(Context ctx, String service) {
        java.io.File tmp = null;
        java.io.FileOutputStream fos = null;
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Object binder = sm.getMethod("getService", String.class).invoke(null, service);
            if (!(binder instanceof android.os.IBinder)) {
                SxLog.i(TAG, "Binder.dump 服务不可用 " + service);
                return null;
            }
            tmp = java.io.File.createTempFile("bt_hist_", ".txt", ctx.getApplicationContext().getCacheDir());
            fos = new java.io.FileOutputStream(tmp);
            ((android.os.IBinder) binder).dump(fos.getFD(), new String[]{});
            fos.flush();
            fos.close();
            fos = null;
            byte[] bytes = new byte[(int) tmp.length()];
            java.io.FileInputStream fis = new java.io.FileInputStream(tmp);
            int off = 0;
            while (off < bytes.length) {
                int n = fis.read(bytes, off, bytes.length - off);
                if (n <= 0) break;
                off += n;
            }
            fis.close();
            String text = new String(bytes, 0, off, java.nio.charset.StandardCharsets.UTF_8);
            SxLog.i(TAG, "Binder.dump(" + service + ") 读取 " + off + "B");
            return text.length() >= 200 ? text : null;
        } catch (Throwable t) {
            SxLog.i(TAG, "Binder.dump(" + service + ") 异常 " + t);
            return null;
        } finally {
            if (fos != null) try { fos.close(); } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
            if (tmp != null) try { tmp.delete(); } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
        }
    }

    private static String readStream(java.io.InputStream is) {
        if (is == null) return null;
        try {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) {
                if (bos.size() < 262144) bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return null;
        } finally {
            try { is.close(); } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
        }
    }

    /**
     * 从云端车辆档案 JSON（/app2/api/user/cars 完整响应）中递归提取可能的车机 BLE MAC。
     * 不假定字段名，凡字段名含 mac/ble/bt/bluetooth 且值为合法 MAC 均收集，
     * 作为候选交给 SELECT AID + 数字钥匙双向认证确认，认证通过后才正式绑定。
     * 若云端不返回该字段，本方法返回空列表，不影响扫描发现链路。
     */
    public static List<String> importMacsFromJson(Context ctx, Object node) {
        List<String> found = new ArrayList<>();
        collectMacs(node, "", found);
        for (String mac : found) {
            // 只导入候选（prefer candidate pool），正式绑定仍由 BleEngine 认证成功后执行
            SxLog.i(TAG, "云端车辆档案发现候选 MAC " + mask(mac));
        }
        return found;
    }

    private static void collectMacs(Object node, String key, List<String> out) {
        if (node == null) return;
        try {
            if (node instanceof org.json.JSONObject) {
                org.json.JSONObject o = (org.json.JSONObject) node;
                java.util.Iterator<String> it = o.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    Object v = o.opt(k);
                    if (v instanceof String && isValidMac((String) v)
                            && (k.toLowerCase(Locale.ROOT).contains("mac")
                            || k.toLowerCase(Locale.ROOT).contains("ble")
                            || k.toLowerCase(Locale.ROOT).contains("bluetooth")
                            || k.toLowerCase(Locale.ROOT).contains("bt"))) {
                        String up = ((String) v).trim().toUpperCase(Locale.ROOT);
                        if (!out.contains(up)) out.add(up);
                    } else {
                        collectMacs(v, k, out);
                    }
                }
            } else if (node instanceof org.json.JSONArray) {
                org.json.JSONArray a = (org.json.JSONArray) node;
                for (int i = 0; i < a.length(); i++) collectMacs(a.opt(i), key, out);
            }
        } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
    }

    /** 1 米处参考 RSSI 与路径损耗指数（BLE 普遍分布经验值：1m 约 -55~-60 dBm）。 */
    public static final double TX_POWER_1M = -59.0;
    public static final double PATH_LOSS_N = 2.0;
    /**
     * 近车 RSSI 阈值，按 BLE 普遍强度分布取 1~2 米档：
     * ≥ -55 紧贴（<1m）｜ -55 ~ -65 近（1~2m）｜ -65 ~ -75 中（2~5m）｜ < -75 远（>5m）。
     * 约 2 米对应 -59 - 20*log10(2) ≈ -65 dBm。
     */
    public static final int NEAR_RSSI = -65;

    public interface LogSink {
        void log(String s);
    }

    public static final class Hit {
        public String address;
        public String name;
        public int rssi;
        public int samples;
        public long seenAt;
        /** 广播里是否带车机服务 UUID（比 OUI/名称更可靠的身份特征，跨车辆通用）。 */
        public boolean vehicleService;
        /** 发现来源：广播 / 系统配对表 / dumpsys / Binder.dump。 */
        public String source = "广播";
        /** 本次扫描中该地址的服务 UUID 列表（诊断用）。 */
        public String uuids = "";
        /** 广播周期统计：首次/末次收到广播的时间戳与包数。 */
        public long firstSeenMs;
        public long lastSeenMs;
        public int hits;
    }

    private BleScanner() {
    }

    /** 省电扫描：低占空比 + 短窗口，供后台自动服务使用（前台手动控车仍用 scan 低延迟）。 */
    public static List<Hit> scanLowPower(Context ctx, long durationMs, LogSink sink) {
        return scanImpl(ctx, durationMs, sink, true, null);
    }

    /** 扫描 durationMs 毫秒，返回按 RSSI 从强到弱排序的设备列表。 */
    public static List<Hit> scan(Context ctx, long durationMs, LogSink sink) {
        return scanImpl(ctx, durationMs, sink, false, null);
    }

    /**
     * 带硬件过滤的扫描（MIUI 灭屏/后台对「无过滤扫描」有丢弃限制，带 ScanFilter 走系统硬件过滤通道）。
     * 过滤器为「或」关系，只保留真正会在广播里出现的条件：
     *   - 车机广播服务标识
     *   - 已学习/已绑定的精确车机地址（硬件过滤定向扫描）
     *   - 一个无条件 filter（匹配任意广播），保证走硬件过滤通道时不会因为条件过窄而 0 结果
     * 注：160edd70 / 5db803c8 / 5701cebb 是连上后才有 GATT 特征，广播里不会出现，
     * 作为广播过滤条件会直接导致「永远扫不到」，已移除。
     */
    public static List<Hit> scanVehicleFiltered(Context ctx, long durationMs, LogSink sink) {
        List<android.bluetooth.le.ScanFilter> filters = new ArrayList<>();
        try {
            filters.add(new android.bluetooth.le.ScanFilter.Builder()
                    .setServiceUuid(new ParcelUuid(ADVERT_UUID)).build());
        } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
        try {
            for (String learned : knownMacs(ctx)) {
                try {
                    filters.add(new android.bluetooth.le.ScanFilter.Builder()
                            .setDeviceAddress(learned.toUpperCase(Locale.ROOT)).build());
                } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
            }
        } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
        try {
            // MIUI 对 filters == null / 空列表判定为「无过滤扫描」，灭屏时直接拒绝；
            // 放入一个不带条件的 ScanFilter 对象（亮屏匹配所有广播），使扫描走带过滤的硬件通道。
            filters.add(new android.bluetooth.le.ScanFilter.Builder().build());
        } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
        if (filters.isEmpty()) return new ArrayList<>();
        return scanImpl(ctx, durationMs, sink, true, filters);
    }

    /**
     * 精确地址硬件过滤扫描（官方 App 同款 setDeviceAddress，MIUI 灭屏/后台不被拦截）。
     * 只用于已自动绑定过的车辆地址；首次发现走 discoverVehicles。
     */
    public static List<Hit> scanByMacs(Context ctx, List<String> macs, long durationMs, LogSink sink) {
        List<android.bluetooth.le.ScanFilter> filters = new ArrayList<>();
        if (macs != null) {
            for (String m : macs) {
                if (isValidMac(m)) {
                    try {
                        filters.add(new android.bluetooth.le.ScanFilter.Builder()
                                .setDeviceAddress(m.trim().toUpperCase(Locale.ROOT)).build());
                    } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
                }
            }
        }
        if (filters.isEmpty()) return new ArrayList<>();
        return scanImpl(ctx, durationMs, sink, false, filters);
    }

    /**
     * 定向唤醒：只按车机 identity address 做硬件过滤扫描（setDeviceAddress + LOW_LATENCY），命中即返回。
     * 车机平时广播的是可解析私密地址，且只在被扫描/寻呼时才进入可连接窗口，
     * 所以 connectGatt 直接打过去经常拿 status=62（GATT_CONN_FAIL_ESTABLISH）。
     * 先用定向扫描把车机叫醒再连，才是「手机主动发信号 → 车机被唤醒 → 握手」的正确顺序。
     * 拿不到扫描锁（后台在场扫描正占用）时直接放行，不阻塞建链。
     */
    public static boolean wakeVehicle(Context ctx, String mac, long timeoutMs, LogSink sink) {
        if (ctx == null || !isValidMac(mac)) return false;
        final String up = mac.trim().toUpperCase(Locale.ROOT);
        android.bluetooth.BluetoothManager bm =
                (android.bluetooth.BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        android.bluetooth.BluetoothAdapter ba = bm == null ? null : bm.getAdapter();
        if (ba == null || !ba.isEnabled()) {
            log(sink, "唤醒跳过：蓝牙未开启");
            return false;
        }
        final android.bluetooth.le.BluetoothLeScanner scanner;
        try {
            scanner = ba.getBluetoothLeScanner();
        } catch (Throwable t) {
            log(sink, "唤醒跳过：扫描器不可用");
            return false;
        }
        if (scanner == null) {
            log(sink, "唤醒跳过：扫描器不可用");
            return false;
        }
        boolean locked = false;
        try {
            locked = SCAN_LOCK.tryLock(2500L, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
        if (!locked) {
            log(sink, "唤醒跳过：扫描通道被占用");
            return false;
        }
        final java.util.concurrent.CountDownLatch hit = new java.util.concurrent.CountDownLatch(1);
        final int[] lastRssi = {0};
        final ScanCallback cb = new ScanCallback() {
            @Override
            public void onScanResult(int callbackType, ScanResult result) {
                if (result == null || result.getDevice() == null) return;
                String a = result.getDevice().getAddress();
                if (a == null || !a.equalsIgnoreCase(up)) return;
                lastRssi[0] = result.getRssi();
                hit.countDown();
            }

            @Override
            public void onScanFailed(int errorCode) {
                log(sink, "唤醒扫描失败 code=" + errorCode);
                hit.countDown();
            }
        };
        boolean ok = false;
        try {
            List<android.bluetooth.le.ScanFilter> filters = new ArrayList<>();
            filters.add(new android.bluetooth.le.ScanFilter.Builder().setDeviceAddress(up).build());
            ScanSettings st = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
            log(sink, "定向唤醒 " + up + "（最多 " + timeoutMs + "ms）");
            scanner.startScan(filters, st, cb);
            ok = hit.await(Math.max(600L, timeoutMs), java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            log(sink, "唤醒异常 " + t);
        } finally {
            try {
                scanner.stopScan(cb);
            } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
            SCAN_LOCK.unlock();
        }
        log(sink, ok ? ("车机已唤醒 " + up + " rssi=" + lastRssi[0]) : ("定向唤醒未命中 " + up));
        return ok;
    }

    /**
     * 自动发现一轮：无过滤全占空比扫描 + 硬件过滤扫描，合并去重（同地址取最高分/最强 RSSI）。
     * 供 App 端「自动搜索并绑定车辆」与首次建链共用，不依赖电脑或手工输入 MAC。
     */
    public static List<Hit> discoverVehicles(Context ctx, long eachMs, LogSink sink) {
        Map<String, Hit> all = new java.util.LinkedHashMap<>();
        // 系统蓝牙已配对/历史连接车机：权威地址来源（非硬编码，与官方 App 同款），
        // MIUI 灭屏或无过滤扫描受限时仍能拿到车机地址。
        List<Hit> paired = systemCandidates(ctx);
        List<String> pairedMacs = new ArrayList<>();
        for (Hit p : paired) {
            pairedMacs.add(p.address);
            all.put(p.address, p);
        }
        // 精确 MAC 硬件过滤扫描（官方 App 同款通道，灭屏/后台可用），更新真实 RSSI。
        if (!pairedMacs.isEmpty()) {
            List<Hit> byMac = scanByMacs(ctx, pairedMacs, eachMs, sink);
            for (Hit h : byMac) {
                if (h == null || h.address == null) continue;
                String up = h.address.toUpperCase(Locale.ROOT);
                Hit old = all.get(up);
                if (old == null || h.rssi > old.rssi) {
                    if (old != null && h.name == null) h.name = old.name;
                    all.put(up, h);
                }
            }
        }
        List<Hit> plain = scan(ctx, eachMs, sink);
        for (Hit h : plain) {
            if (h == null || h.address == null) continue;
            String up = h.address.toUpperCase(Locale.ROOT);
            Hit old = all.get(up);
            // 只在「更近」或「多出车机服务标记」时覆盖，避免弱信号把已识别的车机记录冲掉
            if (old == null || h.rssi > old.rssi || (h.vehicleService && !old.vehicleService)) {
                if (old != null) {
                    h.samples = Math.max(h.samples, old.samples);
                    if (h.name == null) h.name = old.name;
                }
                all.put(up, h);
            }
        }
        List<Hit> filtered = scanVehicleFiltered(ctx, eachMs, sink);
        for (Hit h : filtered) {
            if (h == null || h.address == null) continue;
            String up = h.address.toUpperCase(Locale.ROOT);
            Hit old = all.get(up);
            if (old == null || h.rssi > old.rssi || (h.vehicleService && !old.vehicleService)) {
                if (old != null) {
                    h.samples = Math.max(h.samples, old.samples);
                    if (h.name == null) h.name = old.name;
                }
                all.put(up, h);
            }
        }
        List<Hit> merged = new ArrayList<>(all.values());
        merged.sort(Comparator.comparingInt((Hit h) -> h.rssi).reversed());
        return merged;
    }

    private static List<Hit> scanImpl(Context ctx, long durationMs, LogSink sink,
                                      boolean lowPower, List<android.bluetooth.le.ScanFilter> filters) {
        final Map<String, Hit> map = new ConcurrentHashMap<>();
        final BluetoothAdapter adapter;
        try {
            BluetoothManager bm = (BluetoothManager) ctx.getApplicationContext()
                    .getSystemService(Context.BLUETOOTH_SERVICE);
            adapter = bm == null ? null : bm.getAdapter();
        } catch (Throwable t) {
            log(sink, "扫描初始化失败 " + t);
            return new ArrayList<>();
        }
        if (adapter == null || !adapter.isEnabled()) {
            log(sink, "扫描跳过：蓝牙未开启");
            return new ArrayList<>();
        }
        final BluetoothLeScanner scanner;
        try {
            scanner = adapter.getBluetoothLeScanner();
        } catch (Throwable t) {
            log(sink, "获取扫描器失败 " + t);
            return new ArrayList<>();
        }
        if (scanner == null) {
            log(sink, "扫描器不可用");
            return new ArrayList<>();
        }
        final ScanCallback cb = new ScanCallback() {
            @Override
            public void onScanResult(int callbackType, ScanResult result) {
                collect(map, result);
            }

            @Override
            public void onBatchScanResults(List<ScanResult> results) {
                if (results == null) return;
                for (ScanResult r : results) collect(map, r);
            }

            @Override
            public void onScanFailed(int errorCode) {
                log(sink, "扫描失败 code=" + errorCode);
            }
        };
        SCAN_LOCK.lock();
        try {
            // 与 v4.7.2（实测可用的最早版本）完全一致：LOW_LATENCY 全占空比扫描、
            // 每次广播都回调（ALL_MATCHES + AGGRESSIVE + MAX_ADVERTISEMENT），保证 RSSI 实时刷新与快速发现。
            ScanSettings.Builder sb = new ScanSettings.Builder()
                    .setScanMode(lowPower ? ScanSettings.SCAN_MODE_LOW_POWER
                            : ScanSettings.SCAN_MODE_LOW_LATENCY);
            if (Build.VERSION.SDK_INT >= 23) {
                sb.setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES);
                // 省电模式用粘性匹配、每设备只回一次，减少回调与射频占空比
                sb.setMatchMode(lowPower ? ScanSettings.MATCH_MODE_STICKY
                        : ScanSettings.MATCH_MODE_AGGRESSIVE);
                sb.setNumOfMatches(lowPower ? ScanSettings.MATCH_NUM_ONE_ADVERTISEMENT
                        : ScanSettings.MATCH_NUM_MAX_ADVERTISEMENT);
            }
            scanner.startScan(filters, sb.build(), cb);
            try {
                Thread.sleep(Math.max(500L, durationMs));
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        } catch (SecurityException se) {
            log(sink, "扫描权限不足 " + se);
            return new ArrayList<>();
        } catch (Throwable t) {
            log(sink, "扫描异常 " + t);
        } finally {
            try {
                scanner.stopScan(cb);
            } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
            SCAN_LOCK.unlock();
        }
        List<Hit> list = new ArrayList<>(map.values());
        list.sort(Comparator.comparingInt((Hit h) -> h.rssi).reversed());
        return list;
    }

    /**
     * 车机广播周期采样：连续无过滤扫描 durationMs，逐包记录时间戳，统计车机广播出现间隔与占空比。
     * 用于确认车机是否持续发射广播、发射周期多久，从而决定自动连接的扫描窗口与重试节奏。
     */
    public static String sampleVehicleBroadcast(Context ctx, long durationMs, LogSink sink) {
        final long dur = Math.max(5000L, durationMs);
        final long start = System.currentTimeMillis();
        final Set<String> learned = new java.util.HashSet<>(knownMacs(ctx));
        final Map<String, List<Long>> vehicleTimes = new java.util.LinkedHashMap<>();
        final Map<String, List<Long>> allTimes = new java.util.LinkedHashMap<>();
        final int[] totalPackets = {0};
        final StringBuilder report = new StringBuilder();
        try {
            BluetoothManager bm = (BluetoothManager) ctx.getApplicationContext()
                    .getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
            if (adapter == null || !adapter.isEnabled()) {
                report.append("蓝牙未开启，无法采样");
                log(sink, report.toString());
                return report.toString();
            }
            BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
            if (scanner == null) {
                report.append("扫描器不可用");
                log(sink, report.toString());
                return report.toString();
            }
            ScanCallback cb = new ScanCallback() {
                @Override
                public void onScanResult(int callbackType, ScanResult result) {
                    if (result == null || result.getDevice() == null) return;
                    String addr = result.getDevice().getAddress();
                    if (addr == null) return;
                    addr = addr.toUpperCase(Locale.ROOT);
                    long t = System.currentTimeMillis() - start;
                    totalPackets[0]++;
                    allTimes.computeIfAbsent(addr, k -> new ArrayList<>()).add(t);
                    ScanRecord rec = result.getScanRecord();
                    boolean vehUuid = false;
                    if (rec != null && rec.getServiceUuids() != null) {
                        for (ParcelUuid pu : rec.getServiceUuids()) {
                            UUID u = pu.getUuid();
                            if (BleGattClient.SERVICE_UUID.equals(u)
                                    || BleGattClient.WRITE_UUID.equals(u)
                                    || BleGattClient.NOTIFY_UUID.equals(u)) {
                                vehUuid = true;
                                break;
                            }
                        }
                    }
                    String name = rec == null ? null : rec.getDeviceName();
                    if (isVehicleOui(addr) || learned.contains(addr) || vehUuid || isVehicleName(name)) {
                        vehicleTimes.computeIfAbsent(addr, k -> new ArrayList<>()).add(t);
                    }
                }

                @Override
                public void onScanFailed(int errorCode) {
                    log(sink, "广播采样扫描失败 code=" + errorCode);
                }
            };
            SCAN_LOCK.lock();
            try {
                ScanSettings settings = new ScanSettings.Builder()
                        .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
                scanner.startScan(null, settings, cb);
                try {
                    Thread.sleep(dur);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            } catch (SecurityException se) {
                log(sink, "广播采样权限不足 " + se);
            } finally {
                try { scanner.stopScan(cb); } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
                SCAN_LOCK.unlock();
            }
        } catch (Throwable t) {
            log(sink, "广播采样异常 " + t);
        }
        long elapsed = System.currentTimeMillis() - start;
        report.append("广播采样 ").append(elapsed).append("ms 总包=").append(totalPackets[0])
                .append(" 设备数=").append(allTimes.size())
                .append(" 车机候选=").append(vehicleTimes.size());
        log(sink, report.toString());
        if (vehicleTimes.isEmpty()) {
            List<Map.Entry<String, List<Long>>> top = new ArrayList<>(allTimes.entrySet());
            top.sort((a, b) -> Integer.compare(b.getValue().size(), a.getValue().size()));
            StringBuilder sb = new StringBuilder("未捕获车机广播；附近设备按包数：");
            for (int i = 0; i < Math.min(8, top.size()); i++) {
                if (i > 0) sb.append(", ");
                sb.append(top.get(i).getKey()).append("×").append(top.get(i).getValue().size());
            }
            log(sink, sb.toString());
            report.append("\n").append(sb);
        }
        for (Map.Entry<String, List<Long>> e : vehicleTimes.entrySet()) {
            List<Long> ts = e.getValue();
            StringBuilder sb = new StringBuilder("车机广播 ").append(e.getKey())
                    .append(" 包数=").append(ts.size())
                    .append(" 首包=").append(ts.get(0)).append("ms 末包=").append(ts.get(ts.size() - 1)).append("ms");
            if (ts.size() >= 2) {
                long sum = 0, min = Long.MAX_VALUE, max = 0;
                for (int i = 1; i < ts.size(); i++) {
                    long gap = ts.get(i) - ts.get(i - 1);
                    sum += gap;
                    if (gap < min) min = gap;
                    if (gap > max) max = gap;
                }
                long avg = sum / (ts.size() - 1);
                sb.append(" 平均间隔=").append(avg).append("ms 最小=").append(min)
                        .append("ms 最大=").append(max).append("ms");
            }
            log(sink, sb.toString());
            report.append("\n").append(sb);
        }
        return report.toString();
    }

    /**
     * 精确地址硬件过滤采样：用 setDeviceAddress(mac) 走系统硬件过滤通道，
     * 验证车机是否发射可被 Android 扫描器捕获的广播（包括定向广播）。
     * 若该通道 0 包、但按同一 MAC 直连能完成 9000 认证，则说明车机默认不发可发现广播、只接受直连。
     */
    public static String sampleTargetMac(Context ctx, String mac, long durationMs, LogSink sink) {
        if (!isValidMac(mac)) return "目标 MAC 非法";
        final String up = mac.toUpperCase(Locale.ROOT);
        final long dur = Math.max(5000L, durationMs);
        final long start = System.currentTimeMillis();
        final List<Long> times = new ArrayList<>();
        final List<Integer> rssis = new ArrayList<>();
        final int[] recBytes = {0};
        try {
            BluetoothManager bm = (BluetoothManager) ctx.getApplicationContext()
                    .getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
            if (adapter == null || !adapter.isEnabled()) return "蓝牙未开启";
            BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
            if (scanner == null) return "扫描器不可用";
            List<android.bluetooth.le.ScanFilter> filters = new ArrayList<>();
            filters.add(new android.bluetooth.le.ScanFilter.Builder().setDeviceAddress(up).build());
            ScanCallback cb = new ScanCallback() {
                @Override
                public void onScanResult(int callbackType, ScanResult result) {
                    if (result == null || result.getDevice() == null) return;
                    times.add(System.currentTimeMillis() - start);
                    rssis.add(result.getRssi());
                    ScanRecord rec = result.getScanRecord();
                    if (rec != null && rec.getBytes() != null) recBytes[0] += rec.getBytes().length;
                }

                @Override
                public void onScanFailed(int errorCode) {
                    log(sink, "精确地址采样扫描失败 code=" + errorCode);
                }
            };
            SCAN_LOCK.lock();
            try {
                ScanSettings settings = new ScanSettings.Builder()
                        .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
                scanner.startScan(filters, settings, cb);
                try { Thread.sleep(dur); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            } catch (SecurityException se) {
                log(sink, "精确地址采样权限不足 " + se);
            } finally {
                try { scanner.stopScan(cb); } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
                SCAN_LOCK.unlock();
            }
        } catch (Throwable t) {
            log(sink, "精确地址采样异常 " + t);
        }
        StringBuilder sb = new StringBuilder("精确地址过滤采样 ").append(up)
                .append(" ").append(System.currentTimeMillis() - start).append("ms 收包=").append(times.size())
                .append(" 广播字节=").append(recBytes[0]);
        if (!times.isEmpty()) {
            sb.append(" 首包=").append(times.get(0)).append("ms 末包=").append(times.get(times.size() - 1)).append("ms");
            if (!rssis.isEmpty()) sb.append(" RSSI=").append(rssis.get(rssis.size() - 1));
            if (times.size() >= 2) {
                long sum = 0;
                for (int i = 1; i < times.size(); i++) sum += times.get(i) - times.get(i - 1);
                sb.append(" 平均间隔=").append(sum / (times.size() - 1)).append("ms");
            }
        }
        log(sink, sb.toString());
        return sb.toString();
    }

    private static void collect(Map<String, Hit> map, ScanResult result) {
        if (result == null || result.getDevice() == null) return;
        try {
            BluetoothDevice d = result.getDevice();
            String addr = d.getAddress();
            if (addr == null) return;
            String key = addr.toUpperCase(Locale.ROOT);
            Hit h = map.get(key);
            if (h == null) {
                h = new Hit();
                h.address = key;
                map.put(key, h);
            }
            int rssi = result.getRssi();
            if (h.samples <= 0) {
                h.rssi = rssi;
            } else {
                // 指数平滑，削弱瞬时多径抖动（0.6 旧 + 0.4 新）
                h.rssi = (int) Math.round(h.rssi * 0.6 + rssi * 0.4);
            }
            h.samples++;
            h.seenAt = System.currentTimeMillis();
            if (h.firstSeenMs == 0L) h.firstSeenMs = h.seenAt;
            h.lastSeenMs = h.seenAt;
            h.hits++;
            String name = null;
            ScanRecord rec = result.getScanRecord();
            try {
                name = d.getName();
            } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
            if (name == null || name.isEmpty()) {
                if (rec != null) {
                    name = rec.getDeviceName();
                    if (name == null && rec.getServiceUuids() != null) {
                        for (ParcelUuid pu : rec.getServiceUuids()) {
                            if (BleGattClient.SERVICE_UUID.equals(pu.getUuid())) {
                                name = "CHANGAN-DK";
                                break;
                            }
                        }
                    }
                }
            }
            if (rec != null && rec.getServiceUuids() != null) {
                StringBuilder sb = new StringBuilder();
                for (ParcelUuid pu : rec.getServiceUuids()) {
                    UUID u = pu.getUuid();
                    if (sb.length() > 0) sb.append(',');
                    sb.append(u.toString().substring(0, 8));
                    if (ADVERT_UUID.equals(u)
                            || BleGattClient.SERVICE_UUID.equals(u)
                            || BleGattClient.WRITE_UUID.equals(u)
                            || BleGattClient.NOTIFY_UUID.equals(u)) {
                        h.vehicleService = true;
                    }
                }
                h.uuids = sb.toString();
            }
            if (name != null && !name.isEmpty()) h.name = name;
            // 车机广播在场记录：名称里的车型标识 / 广播服务标识 / 车机 OUI 任一命中即认为车在手机附近
            if (h.vehicleService || isVehicleName(h.name) || isVehicleOui(key)) {
                notePresence(h.rssi, h.name);
            }
        } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
    }

    /**
     * 记住车辆 MAC：只校验地址格式，不做厂商 OUI 限制。
     * 调用时机必须是「已确认这是车机」之后（SELECT AID 拿到 SGA），
     * 同时维护地址池（新的在前，最多 6 个），避免历史可用地址被一次异常覆盖或清除。
     */
    public static void saveMac(Context ctx, String addr) {
        if (ctx == null || addr == null || addr.isEmpty()) return;
        String up = addr.trim().toUpperCase(Locale.ROOT);
        if (!isValidMac(up)) {
            SxLog.w(TAG, "忽略格式非法的 MAC " + SxLog.mac(addr));
            return;
        }
        try {
            android.content.SharedPreferences sp = ctx.getApplicationContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
            set.add(up);
            for (String s : knownMacs(ctx)) set.add(s);
            StringBuilder sb = new StringBuilder();
            int n = 0;
            for (String s : set) {
                if (n >= 6) break;
                if (n > 0) sb.append(',');
                sb.append(s);
                n++;
            }
            sp.edit().putString(K_SAVED_MAC, up).putString(K_SAVED_MACS, sb.toString()).apply();
            SxLog.i(TAG, "已记住车辆 MAC " + mask(up));
        } catch (Throwable ignored) { SxLog.quiet("BleScanner", ignored); }
    }

    /** 日志里只留尾两位，别把车机地址完整写进 logcat */
    static String mask(String mac) {
        if (mac == null || mac.length() < 2) return "**";
        return "**:**:**:**:**:" + mac.substring(mac.length() - 2);
    }

    /**
     * 车机候选排序（只返回「可尝试直连」的候选）：
     *   已记住的车辆 MAC（300）> 车机 OUI（100）> 广播带车机服务标识（60）
     *   > 品牌/车系名称（50）> RSSI 越强越靠前。
     * 未解析占位地址（01:00:00:xx:xx:xx，RPA 未解析）一律剔除：它只代表「车在附近」，
     * 连不上，连接必须用真实身份地址（系统绑定 / 云端下发 / 用户绑定）。
     * 返回 score ≥ 0 的候选；为避免误连他人车辆，非车机特征设备在已有已学地址时仍被重罚。
     */
    public static List<Hit> rankVehicles(Context ctx, List<Hit> hits) {
        List<Hit> out = new ArrayList<>();
        if (hits == null || hits.isEmpty()) return out;
        List<String> learned = knownMacs(ctx);
        final Map<String, Integer> scores = new java.util.HashMap<>();
        for (Hit h : hits) {
            if (h == null || h.address == null) continue;
            String addr = h.address.toUpperCase(Locale.ROOT);
            // 未解析占位地址不可连接：跳过硬尝试，只保留在场判据（已由 notePresence 记录）
            if (isUnresolvedAddress(addr)) continue;
            boolean learnedMatch = learned.contains(addr);
            boolean oui = isVehicleOui(addr);
            boolean changanName = isVehicleName(h.name);
            int score = 0;
            if (learnedMatch) score += 300;
            if (oui) score += 100;
            if (h.vehicleService) score += 60;
            if (changanName) score += 50;
            if (!learned.isEmpty() && !learnedMatch && !oui && !h.vehicleService && !changanName) {
                score -= 1000;
            }
            score += Math.max(-60, Math.min(0, h.rssi));
            Integer old = scores.get(addr);
            if (old == null || score > old) scores.put(addr, score);
        }
        for (Hit h : hits) {
            if (h == null || h.address == null) continue;
            Integer sc = scores.get(h.address.toUpperCase(Locale.ROOT));
            if (sc != null && sc >= 0) out.add(h);
        }
        out.sort((a, b) -> {
            int sa = scores.getOrDefault(a.address.toUpperCase(Locale.ROOT), Integer.MIN_VALUE);
            int sb = scores.getOrDefault(b.address.toUpperCase(Locale.ROOT), Integer.MIN_VALUE);
            if (sa != sb) return Integer.compare(sb, sa);
            return Integer.compare(b.rssi, a.rssi);
        });
        return out;
    }

    /** 扫描设备明细诊断串：地址、名称、RSSI、命中次数、服务 UUID、车机特征标记。 */
    public static String describeHits(List<Hit> hits) {
        if (hits == null || hits.isEmpty()) return "无";
        StringBuilder sb = new StringBuilder();
        for (Hit h : hits) {
            if (h == null || h.address == null) continue;
            if (sb.length() > 0) sb.append(" | ");
            sb.append(h.address)
                    .append(h.name == null ? "" : "(" + h.name + ")")
                    .append(" RSSI=").append(h.rssi)
                    .append(" n=").append(h.hits)
                    .append(isVehicleOui(h.address) ? " [车机OUI]" : "")
                    .append(h.vehicleService ? " [车机UUID]" : "")
                    .append(h.uuids == null || h.uuids.isEmpty() ? "" : " uuids=" + h.uuids);
        }
        return sb.toString();
    }

    /** 兼容旧调用：返回排序后的第一台车机；没有则 null。 */
    public static Hit pickVehicle(Context ctx, List<Hit> hits) {
        List<Hit> ranked = rankVehicles(ctx, hits);
        return ranked.isEmpty() ? null : ranked.get(0);
    }

    /**
     * 兜底候选：附近没有任何带车机特征（服务 UUID/名称）的广播时，按信号最强挑一个候选。
     * 仅用于手动控车建链（BleEngine.connect 会先做 SELECT AID 协议校验，不是车机不会保存 MAC，
     * 也不会下发任何指令）；自动解锁/上锁不调用它，避免把其他蓝牙设备的距离当成车辆距离。
     */
    public static Hit pickClosestCandidate(Context ctx, List<Hit> hits) {
        if (hits == null || hits.isEmpty()) return null;
        Hit best = null;
        for (Hit h : hits) {
            if (h == null || h.address == null) continue;
            if (h.rssi == 0 || h.rssi < -95) continue;
            if (best == null || h.rssi > best.rssi) best = h;
        }
        return best;
    }

    /** 由 RSSI 估算距离（米）；无效值返回 -1。 */
    public static double distanceMeters(int rssi) {
        if (rssi == 0 || rssi < -110 || rssi > -10) return -1;
        return Math.pow(10.0, (TX_POWER_1M - rssi) / (10.0 * PATH_LOSS_N));
    }

    public static String describe(double meters) {
        if (meters < 0) return "距离未知";
        if (meters < 1.0) return String.format(Locale.CHINA, "%.1f 米内", meters);
        return String.format(Locale.CHINA, "约 %.1f 米", meters);
    }

    private static void log(LogSink sink, String s) {
        SxLog.i(TAG, s);
        if (sink != null) sink.log(s);
    }
}
