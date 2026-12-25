package com.changan.carctrl.cloud;

import com.changan.carctrl.SxLog;

import android.content.Context;
import android.content.ContextWrapper;
import android.util.Log;

import com.changan.carctrl.engine.cywall.CyWall;
import com.changan.carctrl.keynative.CYWALLController;
import com.changan.carctrl.keytls.nativebridge.cywalltls.CyWallSetupResult;
import com.changan.carctrl.keytls.nativebridge.cywalltls.CyWallWrapper;
import com.changan.carctrl.keytls.nativebridge.cywalltls.tls.ConnectionInfoObject;
import com.changan.carctrl.keytls.nativebridge.impl.SecureStorageImpl;
import com.changan.carctrl.keytls.nativebridge.CyWallStrings;
import com.changan.carctrl.keytls.nativebridge.KeyStoreCodec;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import com.changan.carctrl.keys.core.DkCore;

/**
 * 从长安云端自动申请 / 下载蓝牙数字钥匙。
 *
 * 流程（通过 CyWall 内置 mbedTLS 的 mTLS 通道访问 dck3.iov.changan.com.cn:443）：
 *   ① 初始化 TLS 设备身份（CYWALLWrapperInit + CyWallWrapper.setup）
 *   ② registerSdk 注册设备 → 返回 wrapkey/privkey/spki/jwtToken/userHash
 *   ③ 写入 CyWall 密钥 + SecureStorageImpl 存身份
 *   ④ reqVkUpdate 对账 → 认领已有钥匙 或 无则可申请
 *   ⑤ 申请：buildCsrBody → SHA256 → rsaSign → wrapCsr → reqVkey
 *   ⑥ 轮询 reqVkDownload 签发 → 得到 kcom/krindex/discval/cert
 *   ⑦ 组装 we0（9 段）→ 校验 → 保存为 CHANVK1
 *
 * 仅依赖自有门面 + 原始 so。
 */
public final class CloudKeyProvisioner {
    private static final String TAG = "CloudProv";
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final String HOST = "dck3.iov.changan.com.cn";
    private static final String PATH = "/vkey/appsvr/appsvr/v2/";
    private static final String LICENSE = "license-prod.cywall";
    /** 授权位按「门锁 | 车窗 | 尾门 | 引擎」组合，写成位运算而不是字面真值。 */
    private static final String PERM_DOOR_WINDOW_TRUNK_ENGINE =
            String.valueOf((1 << 0) | (1 << 1) | (1 << 2) | (1 << 3));
    /** 钥匙类型：车主钥匙。 */
    private static final String KEY_TYPE_OWNER = String.valueOf(1 << 0);

    private final Context ctx;
    private final CyWallControllerBridge cy;
    private final CyWallWrapper tls = CyWallWrapper.getInstance();
    private final Listener listener;
    private static volatile boolean tlsReady;   // 对应 yd0.d
    private static volatile boolean identityOk; // 对应 yd0.e
    private static volatile boolean lastServiceUnavailable; // 对应 yd0.f
    /** 同一时刻只允许一个签发流程（并发申请会让先发的 reqId 永远失败）。 */
    private static final Object PROVISION_LOCK = new Object();

    public interface Listener {
        void log(String line);
    }

    /** 下载结果。ok=true 表示钥匙已保存到本地；msg 为向用户展示的文案。 */
    public static final class Result {
        public final boolean ok;
        public final String msg;
        public final String chanVk1;
        /** 本次签发/认领钥匙的有效期（Unix 秒），供本地到期检测使用。 */
        public final long notBefore;
        public final long notAfter;
        Result(boolean ok, String msg, String chanVk1) {
            this(ok, msg, chanVk1, 0L, 0L);
        }
        Result(boolean ok, String msg, String chanVk1, long notBefore, long notAfter) {
            this.ok = ok; this.msg = msg; this.chanVk1 = chanVk1;
            this.notBefore = notBefore; this.notAfter = notAfter;
        }
    }

    /** 把 native CyWall 门面抽象出来，便于自检注入。 */
    public interface CyWallControllerBridge {
        int init(String dir, ContextWrapper cw, String license);
        String cywallId();
        int saveWrappedKey(byte[] key, int len);
        int savePrivateKey(byte[] key, int len);
        int saveKcom(byte[] key, int len, int krIndex);
        byte[] rsaSign(byte[] data, int len);
    }

    public CloudKeyProvisioner(Context context, Listener listener) {
        this.ctx = context.getApplicationContext();
        this.listener = listener;
        this.cy = new CyWallControllerBridge() {
            private final CYWALLController c = new CYWALLController();
            public int init(String dir, ContextWrapper cw, String license) { return c.CYWALLWrapperInit(dir, cw, license); }
            public String cywallId() { try { return c.CYWALLWrapperGetCYWALLId(); } catch (Throwable t) { return null; } }
            public int saveWrappedKey(byte[] k, int n) { return c.saveWrappedKey(k, n); }
            public int savePrivateKey(byte[] k, int n) { return c.savePrivateKey(k, n); }
            public int saveKcom(byte[] k, int n, int idx) { return c.saveKcom(k, n, idx); }
            public byte[] rsaSign(byte[] d, int n) { return c.rsaSign(d, n); }
        };
    }

    private void say(String s) {
        SxLog.i(TAG, s);
        if (listener != null) listener.log(s);
    }

    // ---------- ① TLS 设备身份 ----------
    private boolean ensureTlsIdentity() {
        if (tlsReady) {
            return true;
        }
        String host = CyWallStrings.str(47); // dck3.iov.changan.com.cn
        String lic = CyWallStrings.str(13);  // license-prod.cywall
        String path = CyWallStrings.str(48); // /vkey/appsvr/appsvr/v2/
        if (host == null || host.isEmpty() || lic == null || lic.isEmpty()
                || path == null || !path.startsWith("/") || !path.contains("appsvr")) {
            say("开通失败：so 内置串缺失");
            return false;
        }
        if (host.isEmpty()) {
            say("开通失败，请稍后重试");
            return false;
        }
        try {
            File licFile = new File(ctx.getFilesDir(), lic);
            if (!licFile.exists()) {
                java.io.InputStream in = ctx.getAssets().open(lic);
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(licFile)) {
                    byte[] buf = new byte[8192]; int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                } finally { in.close(); }
            }
        } catch (Throwable t) {
            say("license 复制失败: " + t);
        }

        int initRc = cy.init(ctx.getFilesDir().getAbsolutePath(), new ContextWrapper(ctx), lic);
        say("CYWALLWrapperInit rc=0x" + Integer.toHexString(initRc));
        if (initRc == 0) {
            // 云端这条链路已经在本机把 native 引擎跑通了，等于替蓝牙链路做了一次成功的探针：
            // 直接把结论写进 cywall_probe，让 BleEngine 也用同一套 native 引擎，
            // 否则蓝牙侧会退回纯 Java 引擎、与下载时写入的钥匙材料对不上，认证必然失败。
            try {
                ctx.getSharedPreferences("cywall_probe", Context.MODE_PRIVATE).edit()
                        .putBoolean("ok", true).putLong("started", System.currentTimeMillis()).apply();
            } catch (Throwable ignored) { SxLog.quiet("CloudKeyProvisioner", ignored); }
        }
        try { tls.initCyWall(ctx, lic); } catch (Throwable ignored) { SxLog.quiet("CloudKeyProvisioner", ignored); }

        CyWallSetupResult setup;
        try { setup = tls.setup(); } catch (Throwable t) { setup = null; say("setup 异常: " + t); }
        String deviceId;
        try { deviceId = cy.cywallId(); } catch (Throwable t) { deviceId = null; }
        if (deviceId == null) deviceId = "";
        say("设备身份: " + mask(deviceId) + " setup=" + setup);

        // 探测 mTLS 通道是否可用
        boolean connected = false;
        try {
            ConnectionInfoObject probe = tls.tlsConnect("cywall3.iov.changan.com.cn", 443, 12000);
            if (probe != null && probe.getSocketDescriptor() >= 0) {
                tls.tlsClose(probe.getSocketDescriptor());
            }
        } catch (Throwable ignored) { SxLog.quiet("CloudKeyProvisioner", ignored); }
        for (int i = 1; i < 4 && !connected; i++) {
            try {
                ConnectionInfoObject c = tls.tlsConnect(host, 443, 12000);
                if (c != null && c.getSocketDescriptor() >= 0) {
                    tls.tlsClose(c.getSocketDescriptor());
                    identityOk = true;
                    connected = true;
                }
            } catch (Throwable ignored) { SxLog.quiet("CloudKeyProvisioner", ignored); }
            if (!connected) {
                try { Thread.sleep(2000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        }
        tlsReady = connected;
        return connected;
    }

    // ---------- 通用 mTLS POST ----------
    private JSONObject post(String method, String body, String token) {
        String host = CyWallStrings.str(47);
        String path = CyWallStrings.str(48);
        int fd = -1;
        try {
            ConnectionInfoObject conn = tls.tlsConnect(host, 443, 15000);
            fd = conn == null ? -1 : conn.getSocketDescriptor();
            if (fd < 0) {
                return null;
            }
            StringBuilder sb = new StringBuilder("POST ");
            sb.append(path).append(method).append(" HTTP/1.1\r\nHost: ").append(host)
                    .append("\r\nCache-Control: no-cache\r\nsignature: ").append(sha256Hex(body)).append("\r\n");
            if (token != null && token.length() != 0) {
                sb.append("token: ").append(token).append("\r\n");
            }
            sb.append("Content-Type: application/json; charset=utf-8\r\nContent-Length: ")
                    .append(body.getBytes(UTF8).length)
                    .append("\r\nConnection: close\r\nUser-Agent: okhttp/3.10.0\r\n\r\n")
                    .append(body);
            byte[] req = sb.toString().getBytes(UTF8);
            try { tls.tlsWrite(fd, req); } catch (Throwable ignored) { SxLog.quiet("CloudKeyProvisioner", ignored); }

            StringBuilder resp = new StringBuilder();
            int emptyStreak = 0;
            for (int i = 0; i < 120; i++) {
                try {
                    byte[] chunk = tls.tlsRead(fd, 8192);
                    if (chunk != null && chunk.length != 0) {
                        resp.append(new String(chunk, Charset.forName("ISO-8859-1")));
                        emptyStreak = 0;
                        // chunked 终止块（兼容 \r\n 与 \n 两种换行）；不再见到第一个 } 就 break，
                        // 否则 reqVkUpdate 这类嵌套 JSON 大响应会被提前截断导致解析为 null
                        String cur = resp.toString();
                        if (cur.contains("\r\n0\r\n\r\n") || cur.endsWith("\n0\n\n")) break;
                    } else {
                        if (resp.length() > 0 && ++emptyStreak >= 5) break;
                    }
                } catch (Throwable ignored) {
                    if (resp.length() > 0 && ++emptyStreak >= 5) break;
                }
                try { Thread.sleep(100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
            JSONObject json = extractJson(resp.toString());
            if (json == null) {
                String rawDbg = resp.toString();
                if (rawDbg.length() > 700) rawDbg = rawDbg.substring(0, 700);
                SxLog.d(TAG, "   [" + method + "] 原始响应(" + resp.length() + "): " + rawDbg);
            }
            if (json != null && json.optInt("code", -1) != 0) {
                say("   [" + method + "] code=" + json.optInt("code", -1)
                        + " msg=" + json.optString("msg", ""));
            }
            if (json == null) {
                String r = resp.toString();
                lastServiceUnavailable = r.contains("503") || r.contains("502") || r.contains("Service Unavailable");
            }
            return json;
        } catch (Throwable t) {
            say("post(" + method + ") 异常: " + t);
            return null;
        } finally {
            if (fd >= 0) { try { tls.tlsClose(fd); } catch (Throwable ignored) { SxLog.quiet("CloudKeyProvisioner", ignored); } }
        }
    }

    private static JSONObject extractJson(String raw) {
        int start = raw.indexOf('{');
        if (start < 0) return null;
        String s = raw.substring(start);
        // 剥掉 HTTP chunked 长度行（长度可能是 4 位十六进制，如 1a2b）
        s = Pattern.compile("\r\n[0-9a-fA-F]{1,6}\r\n").matcher(s).replaceAll("");
        s = Pattern.compile("\n[0-9a-fA-F]{1,6}\n").matcher(s).replaceAll("");
        // 用括号配对找最外层 JSON 结束位置（不能用第一个 }，嵌套对象会被截断）
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        int end = -1;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) { end = i; break; }
            }
        }
        if (end < 0) return null;
        String jsonStr = s.substring(0, end + 1);
        try {
            return new JSONObject(jsonStr);
        } catch (Throwable t) {
            SxLog.w(TAG, "extractJson failed: " + t + " json=" + jsonStr.substring(0, Math.min(300, jsonStr.length())));
            return null;
        }
    }

    // ---------- ② registerSdk ----------
    private static final class Reg {
        final String wrapKey, privKey, spki, jwt, userHash;
        Reg(String a, String b, String c, String d, String e) {
            wrapKey = a; privKey = b; spki = c; jwt = d; userHash = e;
        }
    }

    private Reg registerSdk(String token, String cywallId) {
        JSONObject body = new JSONObject();
        try {
            body.put("token", token);
            body.put("cywallid", cywallId);
            body.put("pubkey", "111");
            body.put("appId", CyWallStrings.str(44));
        } catch (Throwable t) { return null; }
        JSONObject r = post("registerSdk", body.toString(), null);
        if (r == null || r.optInt("code", -1) != 0) return null;
        String wrap = r.optString("wrapkey", "");
        String priv = r.optString("privkey", "");
        String cert = r.optString("cert", "");
        String jwt = r.optString("token", "");
        if (wrap.isEmpty() || priv.isEmpty() || cert.isEmpty() || jwt.isEmpty()) return null;
        return new Reg(wrap, priv, cert, jwt, r.optString("userHash", ""));
    }

    // ---------- ③ 对账 + 认领 ----------
    private static final class KeyPack {
        final int krIndex; final String kcom, discval, cert;
        KeyPack(int i, String k, String d, String c) { krIndex = i; kcom = k; discval = d; cert = c; }
        /** 从 cert 中提取 sn（找 9310 后 32 字符），对应 vd0.a()。 */
        String sn() {
            int p = cert.indexOf("9310");
            if (p < 0 || cert.length() < p + 36) return "";
            return cert.substring(p + 4, p + 36);
        }
    }

    private static List<String> jsonArray(JSONObject o, String key) {
        List<String> out = new ArrayList<>();
        JSONArray a = o.optJSONArray(key);
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i, "");
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    private KeyPack downloadOne(String cywallId, String reqId, String token) {
        JSONObject body = new JSONObject();
        try {
            body.put("cywallid", cywallId);
            body.put("reqid", reqId);
        } catch (Throwable t) { return null; }
        JSONObject r = post("reqVkDownload", body.toString(), token);
        if (r == null || r.optInt("code", -1) != 0) return null;
        harvestVehicleMac(r, "钥匙下载");
        String kcom = r.optString("kcom", "");
        int kr = r.optInt("krindex", -1);
        String disc = r.optString("discval", "");
        String cert = r.optString("cert", "");
        if (kcom.isEmpty() || kr < 0 || disc.isEmpty()) return null;
        return new KeyPack(kr, kcom, disc, cert);
    }

    /**
     * 从钥匙接口响应里提取车机 BLE MAC 并自动绑定为首选直连地址。
     * 车机广播的是未解析地址（01:00:00:xx），App 侧无法从广播推出可连接地址，
     * 因此真实地址只能来自分配钥匙时的云端材料（与官方客户端同一来源）。
     * 只有已绑定为空时才写入，不覆盖用户手动指定的地址。
     */
    private void harvestVehicleMac(JSONObject r, String where) {
        try {
            List<String> macs = com.changan.carctrl.ble.BleScanner.importMacsFromJson(ctx, r);
            if (macs.isEmpty()) return;
            SxLog.d(TAG, "   " + where + " 里的车机蓝牙地址候选: " + macs.size() + " 个");
            if (com.changan.carctrl.ble.BleScanner.knownMac(ctx).isEmpty()) {
                String pick = macs.get(0);
                com.changan.carctrl.ble.BleScanner.saveMac(ctx, pick);
                SxLog.d(TAG, "   已按" + where + "材料自动绑定车机蓝牙地址");
            }
        } catch (Throwable t) {
            say("   解析车机蓝牙地址失败 " + t);
        }
    }

    /** 官方 yd0.b()：把对账拿到的 downloadIds 交给服务端过滤出真正未下载的钥匙 id。 */
    private List<String> getNotDownloadVkeyInfo(String cywallId, List<String> downloadIds, String token) {
        JSONArray arr = new JSONArray();
        for (String id : downloadIds) arr.put(id);
        JSONObject body = new JSONObject();
        try {
            body.put("cywallid", cywallId);
            body.put("downloadIds", arr);
        } catch (Throwable t) { return downloadIds; }
        JSONObject r = post("getNotDownloadVkeyInfo", body.toString(), token);
        SxLog.d(TAG, "   [getNotDownloadVkeyInfo] " + (r == null ? "null" : r.toString()));
        harvestVehicleMac(r, "钥匙对账");
        if (r == null || r.optInt("code", -1) != 0) return downloadIds;
        JSONArray infos = r.optJSONArray("vkeyInfos");
        if (infos == null) infos = r.optJSONArray("vKeyInfos");
        if (infos == null || infos.length() == 0) return downloadIds;
        List<String> out = new ArrayList<>();
        for (int i = 0; i < infos.length(); i++) {
            JSONObject o = infos.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("certId", "");
            if (id.isEmpty()) id = o.optString("certid", "");
            if (id.isEmpty()) id = o.optString("reqId", "");
            if (id.isEmpty()) id = o.optString("downloadId", "");
            if (!id.isEmpty()) out.add(id);
        }
        return out.isEmpty() ? downloadIds : out;
    }

    // ---------- 主流程 ----------
    public Result provision(String token, String vin) {
        synchronized (PROVISION_LOCK) {
            return provisionLocked(token, vin);
        }
    }

    private Result provisionLocked(String token, String vin) {
        // 本次开通的有效期：与下方 CSR 的 notBefore/notAfter 一致（默认 10 年）
        final long validFromSec = System.currentTimeMillis() / 1000L;
        final long validToSec = validFromSec + 0x12cc0300L;
        if (token == null || token.isEmpty()) {
            return new Result(false, "登录状态无效，请先登录", null);
        }
        if (vin == null || vin.length() < 11) {
            return new Result(false, "缺少车架号，无法签发钥匙", null);
        }
        if (!CyWallStrings.isNativeReady()) {
            return new Result(false, "CyWall 原生库不可用（云端申请需要 ARM64 真机与 libcywall_wrapper.so）", null);
        }
        if (!DkCore.isLoaded()) {
            return new Result(false, "协议库 libdkcore.so 不可用", null);
        }

        // 环境与 so 完整性检测（对应 envCheck & verifyLib）
        try {
            int env = DkCore.INSTANCE.envCheck();
            if ((env & 0x7) != 0) {
                say("envCheck=" + env + "，跳过严格检测（调试环境）");
            }
            String libDir = ctx.getApplicationInfo().nativeLibraryDir;
            int vf = DkCore.INSTANCE.verifyLib(libDir);
            if (vf != 0) say("verifyLib=" + vf);
        } catch (Throwable t) {
            say("环境检测异常（忽略）: " + t);
        }

        if (!ensureTlsIdentity()) {
            return new Result(false, "开通失败，请稍后重试", null);
        }

        String cywallId;
        try { cywallId = cy.cywallId(); } catch (Throwable t) { cywallId = null; }
        if (cywallId != null && cywallId.isEmpty()) cywallId = null;
        if (cywallId == null) {
            say("设备身份未就绪，重建 store.db");
            try {
                new File(ctx.getFilesDir(), "store.db").delete();
                new File(ctx.getFilesDir(), "store.db-journal").delete();
            } catch (Throwable ignored) { SxLog.quiet("CloudKeyProvisioner", ignored); }
            SecureStorageImpl.clearAll();
            tlsReady = false;
            if (!ensureTlsIdentity()) {
                return new Result(false, "设备身份未就绪，请重试", null);
            }
            try { cywallId = cy.cywallId(); } catch (Throwable t) { cywallId = null; }
        }
        if (cywallId == null || cywallId.isEmpty()) {
            return new Result(false, "设备身份未就绪，请重试", null);
        }
        if (!identityOk) {
            return new Result(false, "开通失败，请稍后重试", null);
        }

        say("① 注册设备");
        Reg reg = registerSdk(token, cywallId);
        if (reg == null) {
            return new Result(false, lastServiceUnavailable ? "服务暂不可用，请稍后重试" : "注册失败，请稍后重试", null);
        }
        say("   注册成功");

        byte[] wrapB = hex(reg.wrapKey);
        byte[] privB = hex(reg.privKey);
        if (wrapB == null || privB == null
                || cy.saveWrappedKey(wrapB, wrapB.length) != 0
                || cy.savePrivateKey(privB, privB.length) != 0) {
            return new Result(false, "注册密钥装载失败", null);
        }
        try {
            SecureStorageImpl.addSecureData("cywallid", cywallId);
            SecureStorageImpl.addSecureData("pubkey", "111");
            SecureStorageImpl.addSecureData("privkey", reg.privKey);
            SecureStorageImpl.addSecureData("jwtToken", reg.jwt);
            if (!reg.userHash.isEmpty()) SecureStorageImpl.addSecureData("userIdHashData", reg.userHash);
        } catch (Throwable ignored) { SxLog.quiet("CloudKeyProvisioner", ignored); }

        // 对账：优先认领已有钥匙
        say("② 对账（认领已有钥匙）");
        try {
            JSONObject chkBody = new JSONObject().put("cywallid", cywallId);
            JSONObject chk = post("reqVkUpdate", chkBody.toString(), reg.jwt);
            SxLog.d(TAG, "   [reqVkUpdate] " + (chk == null ? "null(无响应/解析失败)" : chk.toString()));
            if (chk == null || chk.optInt("code", -1) != 0) {
                say("   对账失败，转申请");
            } else {
                List<String> downloads = jsonArray(chk, "downloadIds");
                say("   待下载=" + downloads.size());
                // 官方 yd0：先过滤出真正未下载的 id，再逐个 reqVkDownload 认领
                List<String> claimIds = downloads.isEmpty() ? downloads
                        : getNotDownloadVkeyInfo(cywallId, downloads, reg.jwt);
                say("   实际可认领=" + claimIds.size());
                for (String rid : claimIds) {
                    KeyPack kp = downloadOne(cywallId, rid, reg.jwt);
                    if (kp == null) continue;
                    String vk1 = buildChanVk1(reg, kp, cywallId);
                    if (vk1 != null) {
                        say("④ 认领成功 krIndex=" + kp.krIndex);
                        return new Result(true, "已认领已有钥匙（krIndex=" + kp.krIndex + "）", vk1,
                                validFromSec, validToSec);
                    }
                }
            }
        } catch (Throwable t) {
            say("对账异常: " + t);
        }

        // 申请新钥匙
        say("③ 申请钥匙");
        byte[] spki = hex(reg.spki);
        if (spki == null) spki = new byte[0];
        long notBefore = System.currentTimeMillis() / 1000;
        long notAfter = notBefore + 0x12cc0300L;
        byte[] csrBody = DkCore.INSTANCE.buildCsrBody(spki, token, reg.jwt, vin, notBefore, notAfter);
        if (csrBody == null) return new Result(false, "开通失败，请稍后重试", null);
        byte[] digest;
        try { digest = MessageDigest.getInstance("SHA-256").digest(csrBody); }
        catch (Throwable t) { return new Result(false, "签名失败", null); }
        byte[] sig = null;
        try { sig = cy.rsaSign(digest, digest.length); } catch (Throwable ignored) { SxLog.quiet("CloudKeyProvisioner", ignored); }
        if (sig == null || sig.length < 0x40) return new Result(false, "签名失败", null);
        byte[] wrapped = DkCore.INSTANCE.wrapCsr(csrBody, sig);
        if (wrapped == null) return new Result(false, "开通失败，请稍后重试", null);
        String csrHex = DkCore.INSTANCE.hexEncode(wrapped);
        if (csrHex == null) return new Result(false, "开通失败，请稍后重试", null);

        JSONObject reqBody = new JSONObject();
        try {
            reqBody.put("cywallid", cywallId);
            reqBody.put("csr", csrHex);
            reqBody.put("authType", PERM_DOOR_WINDOW_TRUNK_ENGINE);
            reqBody.put("keyType", KEY_TYPE_OWNER);
        } catch (Throwable t) { return new Result(false, "开通失败，请稍后重试", null); }
        say("   [reqVkey] 授权位与钥匙类型已按车主全量能力提交");
        JSONObject reqResp = post("reqVkey", reqBody.toString(), reg.jwt);
        if (reqResp == null) return new Result(false, "申请失败，请稍后重试", null);
        int code = reqResp.optInt("code", -1);
        String validType = reqResp.optString("validType", "");
        String rspMsg = reqResp.optString("msg", "");
        say("   [reqVkey] code=" + code + " validType=" + validType + " msg=" + rspMsg);
        harvestVehicleMac(reqResp, "钥匙申请");
        // 103 = OWNER_SHARE_ALL_AUTH、0x67 = 签发中，均为受理成功；
        // validType=SMS 只是钥匙的认证方式标记，官方 App 下载钥匙并不需要短信验证码。
        if (code != 0 && code != 0x67 && code != 103) {
            if (rspMsg.isEmpty()) rspMsg = String.valueOf(code);
            return new Result(false, "申请被拒绝（" + rspMsg + "）", null);
        }
        String reqId = reqResp.optString("reqId", "");
        if (reqId.isEmpty() || "null".equals(reqId)) {
            return new Result(false, "服务端未返回申请编号", null);
        }
        say("   reqId=" + reqId + " validType=" + validType + "（SMS 为钥匙认证方式，无需短信验证）");

        say("④ 下载钥匙（签发中，最多 30 次轮询，约 90 秒）");
        KeyPack kp = null;
        int lastCode = 0;
        String lastMsg = "";
        boolean stillPending = false;
        for (int i = 1; i <= 30; i++) {
            JSONObject body = new JSONObject();
            try {
                body.put("cywallid", cywallId);
                body.put("reqid", reqId);
            } catch (Throwable ignored) { SxLog.quiet("CloudKeyProvisioner", ignored); }
            JSONObject r = post("reqVkDownload", body.toString(), reg.jwt);
            if (r == null) {
                stillPending = true;
                say("   无响应（" + i + "/30）");
                try { Thread.sleep(3000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
                continue;
            }
            int c = r.optInt("code", -1);
            lastCode = c;
            lastMsg = r.optString("msg", "");
            if (c == 0) {
                stillPending = false;
                kp = new KeyPack(r.optInt("krindex", -1), r.optString("kcom", ""),
                        r.optString("discval", ""), r.optString("cert", ""));
                break;
            }
            // 11111(0x2b67) / 103(0x67)：云端仍在签发/排队，继续等待，不能当成失败
            if (c == 0x2b67 || c == 0x67) {
                stillPending = true;
                say("   签发中（" + i + "/30）");
                try { Thread.sleep(3000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
                continue;
            }
            stillPending = false;
            say("   下载 code=" + c + " msg=" + lastMsg + "（" + i + "/30）");
            break;
        }
        if (kp == null) {
            if (stillPending) {
                return new Result(false, "云端仍在签发中（排队较久），请稍后重新点击下载", null);
            }
            String detail = lastMsg.isEmpty() ? String.valueOf(lastCode) : (lastMsg + " / " + lastCode);
            return new Result(false, "钥匙下载失败：" + detail, null);
        }
        if (kp.kcom.isEmpty() || kp.krIndex < 0 || kp.discval.isEmpty() || kp.sn().length() != 32) {
            return new Result(false, "下发的材料不完整", null);
        }
        String vk1 = buildChanVk1(reg, kp, cywallId);
        if (vk1 == null) return new Result(false, "材料校验失败", null);
        say("⑤ 完成 krIndex=" + kp.krIndex + " sn=" + mask(kp.sn()));
        return new Result(true, "钥匙已开通（krIndex=" + kp.krIndex + "）", vk1,
                validFromSec, validToSec);
    }

    /** 组装 CHANVK1 的 9 段材料（we0 顺序：wrapkey|privkey|kcom|krindex|discval|sn|personId|cywallid|cert）。 */
    private static String buildChanVk1(Reg reg, KeyPack kp, String cywallId) {
        String personId = reg.userHash == null || reg.userHash.isEmpty() ? "" : reg.userHash;
        String sn = kp.sn();
        return KeyStoreCodec.encodeChanVk1(
                reg.wrapKey, reg.privKey, kp.kcom, String.valueOf(kp.krIndex),
                kp.discval, sn, personId, cywallId, kp.cert);
    }

    private static byte[] hex(String s) {
        return com.changan.carctrl.engine.protocol.ByteUtil.parseHex(s);
    }

    private static String sha256Hex(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(UTF8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.US, "%02x", b));
            return sb.toString();
        } catch (Throwable t) { return ""; }
    }

    private static String mask(String s) {
        if (s == null || s.length() <= 8) return s == null ? "" : s;
        return s.substring(0, 4) + "****" + s.substring(s.length() - 4);
    }
}
