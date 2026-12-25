package com.changan.carctrl.ble;

import com.changan.carctrl.SxLog;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import com.changan.carctrl.BleBridge;
import com.changan.carctrl.R;
import com.changan.carctrl.key.DigitalKeyMaterial;
import com.changan.carctrl.key.DigitalKeyRepository;

import org.json.JSONObject;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 近车自动解锁 + 离车自动上锁（蓝牙长效连接模式）：
 *  - 车机广播的是未解析地址（01:00:00:xx），能拿到 RSSI 但连不上，所以「在场/距离」用广播 RSSI、
 *    按已记住的车机地址直连（autoConnect=false），连上即证明人在车旁；
 *  - 连上后保持链路：2 秒读一次 RSSI 判距离（同时探活），会话 5 分钟到期就地续期，
 *    断开则按 3→5→8→12→18→25→30 秒退避重连，绝不长时间失联；
 *  - RSSI ≥ -65 dBm 且持续 6 秒才解锁（防止只是路过），成功后 3 分钟冷却；
 *  - 断开超过 90 秒视为离车，再由云端确认「熄火 + 未落锁」才自动上锁；
 *  - 从未绑定过车机地址时，才用扫描发现一次，认证成功即入地址池，之后永久走直连。
 * 两个开关互不联动、关闭即彻底停止后台。状态写入 SharedPreferences("dk_vkey") 供页面展示。
 */
public final class NearUnlockService extends Service {
    private static final String TAG = "NearUnlock";
    private static final String CHANNEL = "near_unlock";
    private static final int NOTIF_ID = 43;
    /** 后台扫描间隔（秒）：默认 60，可由用户在「控车 → 蓝牙钥匙 → 高级选项」自定义。 */
    public static final String PREF_INTERVAL_SEC = "auto_interval_sec";
    public static final long DEFAULT_INTERVAL_SEC = 60;
    private static final long UNLOCK_COOLDOWN_MS = 180_000L; // 已自动解锁后 3 分钟内不重复发

    public static final String ACTION_START = "com.changan.carctrl.action.NEAR_UNLOCK_START";
    public static final String ACTION_STOP = "com.changan.carctrl.action.NEAR_UNLOCK_STOP";

    public static final String PREF_ENABLED = "auto_near_unlock";
    public static final String PREF_AT = "auto_at";
    public static final String PREF_RSSI = "auto_rssi";
    public static final String PREF_DIST = "auto_dist";
    public static final String PREF_MSG = "auto_msg";
    public static final String PREF_LAST_UNLOCK = "auto_last_unlock";
    /**
     * 车辆锁状态缓存：1=已上锁，0=已解锁，-1=未知。
     * 下发指令前先看它，杜绝「车已解锁、人坐车里还每 3 分钟刷一次解锁」这类重复下发。
     */
    public static final String PREF_LOCK_STATE = "lock_state_cached";
    public static final String PREF_LOCK_STATE_AT = "lock_state_cached_at";
    /** 连续因「车辆已解锁」跳过解锁的次数：次数越多判定越稳，轮询间隔自动拉长到 10 分钟，省电也省唤醒。 */
    public static final String PREF_UNLOCK_SKIP = "auto_unlock_skip_count";
    /** 锁状态缓存有效期：期间不再重复请求云端车况。 */
    private static final long LOCK_STATE_TTL_MS = 120_000L;
    /** 已解锁状态下的解锁冷却（比正常 3 分钟长，避免人在车里被反复唤醒车机）。 */
    private static final long UNLOCK_SKIP_COOLDOWN_MS = 10 * 60 * 1000L;
    /** 链路期间最近一次观察到的锁态（1/0/-1）：用来识别「0→1」= 用户手动锁车。 */
    public static final String PREF_LOCK_SEEN = "near_lock_seen";
    /** 近处手动上锁的时间戳：静默期内绝不再自动下发解锁。 */
    public static final String PREF_MANUAL_LOCK = "near_manual_lock_at";
    /** 手动上锁静默时长：覆盖「坐车里锁门休息 → 冷却到期被解锁」这类场景。 */
    private static final long MANUAL_LOCK_SILENCE_MS = 30 * 60 * 1000L;
    // 离车自动上锁
    public static final String PREF_AUTO_LOCK = "auto_lock_enabled";
    public static final String PREF_LAST_AUTO_LOCK = "auto_last_lock";
    public static final String PREF_AUTO_LOCK_AT = "auto_lock_at";
    public static final String PREF_AUTO_LOCK_MSG = "auto_lock_msg";
    private static final long AUTO_LOCK_COOLDOWN_MS = 10 * 60 * 1000L; // 10 分钟内不重复下发

    private ScheduledExecutorService exec;
    /** 当前已排定的检测间隔（秒）：间隔变化时才重排定时器，避免被扫描唤醒反复重启打断在途链路。 */
    private volatile long loopIntervalSec = 0;
    /** 显式 ACTION_STOP 停止：onDestroy 不得再自启恢复。 */
    private volatile boolean stopRequested = false;
    /** 合并扫描命中触发的即时复核（最多排队一个）。 */
    private final java.util.concurrent.atomic.AtomicBoolean checkQueued =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    /** 决定「暂不上锁」后的复核节流（避免车远离后每轮都请求云端车况）。 */
    private static final long AUTO_LOCK_RECHECK_MS = 120_000L;
    public static final String PREF_AUTO_LOCK_SKIP = "auto_lock_skip_at";
    /** 上锁失败后的短重试间隔：绝不沿用成功场景的长冷却，否则一次失败等于一段时间内彻底不锁。 */
    private static final long AUTO_LOCK_RETRY_MS = 60_000L;
    /** 发动机状态缓存（1 运行 / 0 熄火 / -1 未知）：运行中一律不下发解锁与上锁。 */
    public static final String PREF_ENGINE_STATE = "engine_state_cached";
    public static final String PREF_ENGINE_STATE_AT = "engine_state_cached_at";
    /** 最后一次「确认车在场」的时间戳：离车判定不能只挂 GATT 断开，链路假死时靠它兜底。 */
    public static final String PREF_LAST_SEEN = "near_last_seen_at";
    /** 后台唤醒被 Android 12+ 限制时的记录（诊断页展示 + 兜底链已启用的证据）。 */
    public static final String PREF_WAKE_BLOCKED_AT = "auto_wake_blocked_at";
    public static final String PREF_WAKE_BLOCKED_MSG = "auto_wake_blocked_msg";
    /** 系统静默扫描命中时间/信号强度：Receiver 写入，checkOnce 快路径直接用来判定距离（免去 2.2s 扫描）。 */
    public static final String PREF_BG_HIT_AT = "bg_hit_at";
    public static final String PREF_BG_HIT_RSSI = "bg_hit_rssi";
    /** 守护闹钟最近一次注册时间（诊断用）。 */
    public static final String PREF_GUARD_AT = "guard_at";
    /** 守护闹钟动作：每 15 分钟自检一次服务是否存活（被系统回收/划掉后自动恢复）。 */
    public static final String ACTION_GUARD = "com.changan.carctrl.action.NEAR_UNLOCK_GUARD";
    /** 离车复核动作：最后一次收到车广播 90 秒后触发一次检测（未发现车则走离车自动上锁判定）。 */
    public static final String ACTION_AWAY = "com.changan.carctrl.action.NEAR_UNLOCK_AWAY";
    /** 守护闹钟周期。 */
    private static final long GUARD_INTERVAL_MS = 15 * 60 * 1000L;
    /** 离车复核延迟（最后一次收到车广播后）。 */
    public static final long AWAY_RECHECK_MS = 90 * 1000L;

    /**
     * 启动近车服务。返回 false 表示 Android 12+ 后台启动前台服务被系统拒绝
     * （ForegroundServiceStartNotAllowedException），调用方应转 wakeFallback()。
     */
    public static boolean start(Context ctx) {
        try {
            Intent it = new Intent(ctx, NearUnlockService.class).setAction(ACTION_START);
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(it);
            else ctx.startService(it);
            return true;
        } catch (Throwable t) {
            SxLog.e(TAG, "start failed", t);
            return false;
        }
    }

    /**
     * 后台唤醒兜底已停用（回退应用直连模式，不再使用系统托管 GATT / 精确闹钟 / 通知拉起）。
     * 保留方法仅用于兼容旧调用。
     */
    public static void wakeFallback(Context ctx) {
        SxLog.i(TAG, "wakeFallback 已停用：当前为应用直连模式，由前台服务按间隔主动扫描");
    }

    private static int piFlags() {
        return Build.VERSION.SDK_INT >= 23
                ? (PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                : PendingIntent.FLAG_UPDATE_CURRENT;
    }

    /**
     * 安排一次自启恢复：延迟 delayMs 后用 AlarmManager 拉起前台服务。
     * 应用已加入电池白名单时属于 Android 12+ 后台启动 FGS 的豁免场景；
     * 同时静默扫描（系统蓝牙栈托管）与 START_STICKY 也会各自尝试拉起，多重保险。
     */
    /** 自启恢复闹钟已停用（回退应用直连模式）。保留方法仅用于兼容旧调用。 */
    public static void scheduleRevive(Context ctx, long delayMs) {
        SxLog.i(TAG, "scheduleRevive 已停用（应用直连模式）");
    }

    /**
     * 离车复核：每次收到车辆广播后重置为「最后一次命中 + 90 秒」。
     * 人带手机离开、广播消失后到点触发一次检测：若此时未发现车辆 → 走 maybeAutoLock（熄火且未落锁才锁）。
     */
    /** 离车复核闹钟已停用（回退应用直连模式）。保留方法仅用于兼容旧调用。 */
    public static void scheduleAwayCheck(Context ctx, long delayMs) {
        SxLog.i(TAG, "scheduleAwayCheck 已停用（应用直连模式）");
    }

    /**
     * 守护闹钟：每 15 分钟自检一次服务是否存活，被系统回收/被划掉后由它重新拉起。
     * 这是「后台一直存活」的最后一道保险。用 setAndAllowWhileIdle（非精确）——
     * 不走精确闹钟通道，不需要 SCHEDULE_EXACT_ALARM 特殊权限，Doze 下同样能唤醒。
     */
    public static void scheduleGuard(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent g = PendingIntent.getForegroundService(ctx, 4312,
                    new Intent(ctx, NearUnlockService.class).setAction(ACTION_GUARD), piFlags());
            long at = System.currentTimeMillis() + GUARD_INTERVAL_MS;
            if (Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, g);
            else am.set(AlarmManager.RTC_WAKEUP, at, g);
            ctx.getSharedPreferences("dk_vkey", Context.MODE_PRIVATE).edit()
                    .putLong(PREF_GUARD_AT, at).apply();
            SxLog.i(TAG, "守护闹钟已排定：" + (GUARD_INTERVAL_MS / 60000) + " 分钟后自检");
        } catch (Throwable t) {
            SxLog.w(TAG, "scheduleGuard failed: " + t);
        }
    }

    /** 开关全部关闭时撤销所有后台闹钟，确保「关闭即彻底停止后台」。 */
    public static void cancelAlarms(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent g = PendingIntent.getForegroundService(ctx, 4312,
                    new Intent(ctx, NearUnlockService.class).setAction(ACTION_GUARD), piFlags());
            am.cancel(g);
            PendingIntent a = PendingIntent.getForegroundService(ctx, 4311,
                    new Intent(ctx, NearUnlockService.class).setAction(ACTION_AWAY), piFlags());
            am.cancel(a);
            PendingIntent r = PendingIntent.getForegroundService(ctx, 4310,
                    new Intent(ctx, NearUnlockService.class).setAction(ACTION_START), piFlags());
            am.cancel(r);
            ctx.getSharedPreferences("dk_vkey", Context.MODE_PRIVATE).edit()
                    .remove(PREF_GUARD_AT).remove(PREF_BG_HIT_AT).apply();
        } catch (Throwable ignored) { SxLog.quiet("NearUnlockService", ignored); }
    }

    public static void stop(Context ctx) {
        try {
            // 只停服务，不改任何开关偏好——两个开关互不联动
            ctx.stopService(new Intent(ctx, NearUnlockService.class));
        } catch (Throwable ignored) { SxLog.quiet("NearUnlockService", ignored); }
    }

    /** 用户可自定义的后台扫描间隔（15s~24h），默认 60s。 */
    public static long intervalSec(Context ctx) {
        try {
            long v = ctx.getSharedPreferences("dk_vkey", Context.MODE_PRIVATE)
                    .getLong(PREF_INTERVAL_SEC, DEFAULT_INTERVAL_SEC);
            return v < 15 ? 15 : Math.min(v, 86400L);
        } catch (Throwable t) {
            return DEFAULT_INTERVAL_SEC;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "近车自动解锁",
                        NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        } catch (Throwable ignored) { SxLog.quiet("NearUnlockService", ignored); }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            // 绝不在这里改开关偏好：两个开关互不联动，用户关掉的开关不能被服务重新打开
            stopRequested = true;
            loopIntervalSec = 0;
            shutdown();
            BleBackgroundScan.stop(this);
            cancelAlarms(this);
            try { stopForeground(true); } catch (Throwable ignored) { SxLog.quiet("NearUnlockService", ignored); }
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_GUARD.equals(action)) {
            // 守护自检：先排下一次，再判断循环是否还活着
            scheduleGuard(this);
            if (exec != null && !exec.isShutdown()) {
                SxLog.i(TAG, "守护自检：服务存活，循环在跑");
                return START_STICKY;
            }
            SxLog.w(TAG, "守护自检：循环已停，重新拉起");
            // 不 return，往下走正常启动流程
        }
        boolean near = prefs().getBoolean(PREF_ENABLED, false);
        boolean lock = prefs().getBoolean(PREF_AUTO_LOCK, false);
        // 两个开关都关闭：立即结束服务，后台完全停止，绝不自动运行
        if (!near && !lock) {
            loopIntervalSec = 0;
            shutdown();
            BleBackgroundScan.stop(this);
            cancelAlarms(this);
            try { stopForeground(true); } catch (Throwable ignored) { SxLog.quiet("NearUnlockService", ignored); }
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            long sec = intervalSec(this);
            String title = near && lock ? "近车解锁 · 离车上锁" : (lock ? "离车自动上锁运行中" : "近车自动解锁运行中");
            String text = near && lock ? "熄火时：约 1~2 米自动解锁，离开 90 秒且未落锁自动上锁；发动机运行中不动作"
                    : (lock ? "熄火且离开车辆 90 秒未落锁时自动上锁；发动机运行中不动作"
                    : "保持与车机的蓝牙长效连接，约 1~2 米内自动解锁；发动机运行中不动作");
            Notification n = buildNotification(title, text);
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Throwable t) {
            SxLog.w(TAG, "startForeground failed: " + t);
        }
        long sec = intervalSec(this);
        SxLog.i(TAG, "onStartCommand（应用直连模式） action=" + action + " near=" + near + " lock=" + lock + " sec=" + sec);
        // 清理旧版本遗留的系统级静默扫描注册；守护闹钟改为排定而非取消（后台必须能自己回来）
        try { BleBackgroundScan.stop(this); } catch (Throwable ignored) { SxLog.quiet("NearUnlockService", ignored); }
        scheduleGuard(this);
        // 服务已在运行（小组件触发 / 通知点击 / 用户回前台）：不重置定时器、不打断在途蓝牙链路，
        // 只补排一次即时探测（合并排队），否则用户点了「开启」要等下一轮 30 秒才见动静。
        if (exec != null && !exec.isShutdown() && loopIntervalSec == sec) {
            scheduleImmediateCheck();
            // START_STICKY：进程被系统回收后由系统重建服务，长效连接不至于静默消失
            return START_STICKY;
        }
        startLoop();
        return START_STICKY;
    }

    private Notification buildNotification(String title, String text) {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CHANNEL);
        else b = new Notification.Builder(this);
        return b.setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setOngoing(true)
                .build();
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("dk_vkey", Context.MODE_PRIVATE);
    }

    private synchronized void startLoop() {
        shutdown();
        long sec = intervalSec(this);
        loopIntervalSec = sec;
        ScheduledThreadPoolExecutor s = new ScheduledThreadPoolExecutor(1, r -> {
            Thread t = new Thread(r, "near-unlock");
            t.setDaemon(true);
            return t;
        });
        s.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        exec = s;
        // 改为「自续期」循环：长效连接时 1~2 秒一轮，探测失败按退避拉长，
        // 不能再用固定 60 秒间隔（那样链路断了要等一分钟才知道）。
        probeBackoffIdx = 0;
        final long gen = ++loopGen;
        s.schedule(() -> linkTick(gen), 0, TimeUnit.MILLISECONDS);
    }

    private void scheduleNext(long delayMs, long gen) {
        final ScheduledExecutorService e = exec;
        if (e == null || e.isShutdown() || gen != loopGen) return;
        try {
            e.schedule(() -> linkTick(gen), Math.max(300L, delayMs), TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) { SxLog.quiet("NearUnlockService", ignored); }
    }

    /** 立即补一次探测（不参与自续期，避免服务被重复启动时多出一条并行轮询链）。 */
    private void scheduleImmediateCheck() {
        final ScheduledExecutorService e = exec;
        if (e == null || e.isShutdown()) return;
        if (!checkQueued.compareAndSet(false, true)) return;
        try {
            probeBackoffIdx = 0; // 立即补一次直连探测，并从最短退避重新计数
            e.schedule(() -> {
                checkQueued.set(false);
                if (loopGen <= 0) return;
                try {
                    linkTickInner();
                } catch (Throwable t) {
                    SxLog.w(TAG, "immediate check failed", t);
                }
            }, 0, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            checkQueued.set(false);
        }
    }

    private synchronized void shutdown() {
        loopGen++; // 让在途的自续期链失效，防止重启后两条链并存
        if (exec != null) {
            try {
                exec.shutdownNow();
            } catch (Throwable ignored) { SxLog.quiet("NearUnlockService", ignored); }
            exec = null;
        }
    }

    // ==================== 长效连接（广播 RSSI 判在场 + 绑定地址直连） ====================
    /** 长效连接状态：linked 已连接 / probing 探测中 / paused 权限或蓝牙不可用。 */
    public static final String PREF_LINK_STATE = "link_state";
    public static final String PREF_LINK_AT = "link_at";
    public static final String PREF_LINK_RSSI = "link_rssi";
    public static final String PREF_LINK_MSG = "link_msg";
    public static final String PREF_LINK_SINCE = "link_since";
    public static final String PREF_LINK_CONNECTS = "link_connects";
    public static final String PREF_LINK_DROPS = "link_drops";
    public static final String PREF_LINK_EVENTS = "link_events";

    /** 链路已建立时的 RSSI 轮询间隔（顺带探活，几乎不耗电）。 */
    private static final long LINK_POLL_MS = 2000L;
    /** 单次直连预算：超时即认为不在场。 */
    private static final long LINK_CONNECT_BUDGET_MS = 7000L;
    /** 近距离需持续这么久才解锁，避免只是从车旁走过。 */
    private static final long LINK_NEAR_HOLD_MS = 6000L;
    /** 断开后的探测退避序列（毫秒），到顶后固定 30 秒一轮。 */
    private static final long[] PROBE_BACKOFF_MS = {3000L, 5000L, 8000L, 12000L, 18000L, 25000L, 30000L};
    /** 断开多久判定为离车，触发自动上锁判定。 */
    private static final long LINK_AWAY_MS = 90_000L;
    /** 弱信号阈值：链路还挂着但信号低于它，视为「已不在车旁」——防 GATT 假死（没断、人已走）。 */
    private static final int LINK_WEAK_RSSI = -88;
    /** WiFi 强信号（在家里/公司固定点）时不主动探测，省掉无意义的车机唤醒。 */
    private static final int WIFI_HOME_RSSI = -70;
    /** WiFi 信号弱于此值即认为「要出门了」，立刻恢复正常探测。 */
    private static final int WIFI_LEAVE_RSSI = -77;
    /** 暂停探测期间，若车就在旁边（车库等）仍维持链路，保证自动解锁可用。 */
    private static final int WIFI_KEEP_LINK_RSSI = -80;

    private boolean wifiHome = false;
    private int wifiRssi = Integer.MIN_VALUE;
    private int lastLinkRssi = Integer.MIN_VALUE;

    /**
     * 采样 WiFi：连着一个信号不错的 WiFi 就暂停探测；信号变弱（准备出门）或断开 WiFi 立即恢复。
     * 读不到 RSSI（无定位权限等）时不介入，避免误把所有场景都当成「在家」而失去自动解锁。
     */
    private void sampleWifi() {
        try {
            android.net.wifi.WifiManager wm =
                    (android.net.wifi.WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) { wifiHome = false; wifiRssi = Integer.MIN_VALUE; return; }
            android.net.wifi.WifiInfo info = wm.getConnectionInfo();
            if (info == null || info.getNetworkId() < 0) {
                wifiHome = false;
                wifiRssi = Integer.MIN_VALUE;
                return;
            }
            int r = info.getRssi();
            if (r == 0 || r <= -120) { // 读不到有效值：不介入
                wifiHome = false;
                wifiRssi = Integer.MIN_VALUE;
                return;
            }
            wifiRssi = r;
            // 迟滞：已判定在家要弱到 WIFI_LEAVE_RSSI 才解除；未判定在家要强到 WIFI_HOME_RSSI 才进入
            if (wifiHome) {
                if (r < WIFI_LEAVE_RSSI) wifiHome = false;
            } else if (r >= WIFI_HOME_RSSI) {
                wifiHome = true;
            }
        } catch (Throwable ignored) {
            wifiHome = false;
            wifiRssi = Integer.MIN_VALUE;
        }
    }

    /** 自适应轮询：越近越快（解锁灵敏），越远越慢（省电）；信号明显变强说明正在靠近，立即提速。 */
    private long pollIntervalFor(int rssi) {
        long base;
        if (rssi >= -75) base = 2000L;
        else if (rssi >= -85) base = 4000L;
        else base = 10_000L;
        boolean approaching = lastLinkRssi != Integer.MIN_VALUE && rssi >= lastLinkRssi + 5;
        lastLinkRssi = rssi;
        if (approaching && base > 2000L) return 2000L;
        return base;
    }

    private int probeBackoffIdx = 0;
    /** 连续认证被拒次数：连续失败说明钥匙/证书在车机侧已失效，需重下发并放慢重试，避免车机反复报「蓝牙钥匙异常」。 */
    private int authFailStreak = 0;
    private long lastReprovisionAt = 0L;
    /** 自续期链的代数：每次 startLoop/shutdown 递增，旧链跑完发现自己已过期就不再续期，避免出现两条并行轮询。 */
    private long loopGen = 0L;
    private long linkUpAt = 0L;
    private long linkLostAt = 0L;
    private long nearSince = 0L;
    private String lastNotifText = "";

    /** 自续期循环：跑完一轮再决定下一轮的间隔，长效连接 2 秒一轮，探测失败按退避拉长。 */
    private void linkTick(long gen) {
        if (gen != loopGen) return; // 旧链：已被 startLoop/shutdown 作废
        long next = 5000L;
        try {
            next = linkTickInner();
        } catch (Throwable t) {
            SxLog.w(TAG, "linkTick failed", t);
            appendLinkEvent("检测异常 " + t);
            next = 8000L;
        } finally {
            scheduleNext(next, gen);
        }
    }

    private long linkTickInner() {
        final SharedPreferences sp = prefs();
        final boolean nearEnabled = sp.getBoolean(PREF_ENABLED, false);
        final boolean lockEnabled = sp.getBoolean(PREF_AUTO_LOCK, false);
        if (!nearEnabled && !lockEnabled) {
            loopIntervalSec = 0;
            shutdown();
            BleBackgroundScan.stop(this);
            cancelAlarms(this);
            try { stopForeground(true); } catch (Throwable ignored) { SxLog.quiet("NearUnlockService", ignored); }
            stopSelf();
            return 60_000L;
        }
        long now = System.currentTimeMillis();
        if (!BlePermissions.hasAll(this) || !BlePermissions.adapterEnabled(this)) {
            try { BleBridge.sharedEngine(this).release(); } catch (Throwable ignored) { SxLog.quiet("NearUnlockService", ignored); }
            saveLinkState("paused", 0, "权限或蓝牙未就绪");
            if (lockEnabled) maybeAutoLock(now, "权限或蓝牙未就绪");
            return 10_000L;
        }
        BleEngine engine = BleBridge.sharedEngine(this);
        // 离车兜底：先判一次再让路。后面任何分支（让路、未解锁、WiFi 省电、权限停顿）提前 return，
        // 都不会漏掉上锁判定——这是「链路假死也不至于永不落锁」的唯一保险。
        awayGate(now, engine, lockEnabled);
        if (engine.isBusy()) {
            return 1500L; // 手动控车/建链优先，后台让路
        }
        // 开机后用户还没解锁时，钥匙材料仍处于加密状态：此时反复连接会让车机收到无效认证，
        // 表现为车端提示「蓝牙钥匙异常」，因此等解锁后再建链。
        if (!userUnlocked()) {
            saveLinkState("paused", 0, "设备未解锁，暂不连接车辆");
            return 15_000L;
        }

        // WiFi 省电：在家里/公司连着一个信号不错的 WiFi 时不主动探测；
        // 但若车就在身边（车库车位，RSSI 够强）则维持链路，自动解锁照常工作。
        sampleWifi();
        if (wifiHome) {
            boolean keep = false;
            if (engine.isLinked()) {
                int r = engine.pingLink(1200);
                keep = r != Integer.MIN_VALUE && r >= WIFI_KEEP_LINK_RSSI;
                if (keep) {
                    // 车就在身边（车库/车位）：这条省电分支也必须刷新在场时间戳与链路信号，
                    // 否则离车兜底会拿不到「人还在车边」的证据，把车里坐着的人误判成已离车。
                    lastLinkRssi = r;
                    if (r >= LINK_WEAK_RSSI) noteSeen(now);
                }
                if (!keep) engine.release();
            }
            if (!keep) {
                lastLinkRssi = Integer.MIN_VALUE;
                saveLinkState("paused", 0, "已连 WiFi（" + wifiRssi + " dBm）暂停探测；WiFi 变弱或断开即恢复");
                return 30_000L;
            }
        }

        // 1) 链路还在：读 RSSI 判距离（同时探活）
        if (engine.isLinked()) {
            int rssi = engine.pingLink(1200);
            if (rssi == Integer.MIN_VALUE) {
                onLinkLost(now, "链路已断开");
                return 1200L;
            }
            if (linkUpAt == 0L) {
                linkUpAt = now;
                sp.edit().putLong(PREF_LINK_SINCE, now).apply();
            }
            if (rssi >= LINK_WEAK_RSSI) noteSeen(now); // 信号够强才算确认在场，弱到不可用即停止刷新
            handleLinkedRssi(engine, rssi, nearEnabled);
            // 保持链路期间按官方节奏发 0x0E/0x01 心跳，避免车机 MCU 侧把会话判空闲
            engine.heartbeatIfDue();
            saveLinkState("linked", rssi, null);
            return pollIntervalFor(rssi);
        }

        // 2) 未连接：按记住的地址主动直连，连上即说明人在车旁
        DigitalKeyMaterial m = autoKey();
        if (m == null) {
            saveLinkState("paused", 0, "数字钥匙不可用，无法建立长效连接");
            return 20_000L;
        }
        String mac = engine.learnedMac();
        if (mac == null) {
            // 从未绑定过车机地址：先用扫描发现一次，认证成功后地址入池，之后永久走直连
            saveLinkState("probing", 0, "尚未绑定车机地址，扫描发现中");
            checkOnce();
            return 8000L;
        }
        saveLinkState("probing", 0, "正在直连 " + mac);
        if (engine.connectDirect(m, mac, LINK_CONNECT_BUDGET_MS)) {
            probeBackoffIdx = 0;
            authFailStreak = 0;
            linkUpAt = System.currentTimeMillis();
            linkLostAt = 0L;
            sp.edit().putLong(PREF_LINK_SINCE, linkUpAt)
                    .putInt(PREF_LINK_CONNECTS, sp.getInt(PREF_LINK_CONNECTS, 0) + 1).apply();
            appendLinkEvent("已建立长效连接 " + mac);
            int rssi = engine.pingLink(1000);
            if (rssi == Integer.MIN_VALUE || rssi >= LINK_WEAK_RSSI) {
                noteSeen(System.currentTimeMillis()); // 刚建链先记为在场，避免建链瞬间被误判离车
            }
            if (rssi != Integer.MIN_VALUE) handleLinkedRssi(engine, rssi, nearEnabled);
            saveLinkState("linked", rssi == Integer.MIN_VALUE ? 0 : rssi, null);
            return 1000L;
        }
        String err = engine.lastError() == null ? "" : engine.lastError();
        onLinkLost(System.currentTimeMillis(), err);
        // 认证被拒（0x6A88 无证书 / 0x6985 / 6A80 等）属于钥匙在车机侧失效，
        // 与链路无关：连续 3 次就重新下发钥匙，并把重试放慢到 60 秒，避免车机反复弹提示。
        if (err.contains("认证被拒") || err.contains("6A88") || err.contains("证书") || err.contains("无应答 code=0x")) {
            authFailStreak++;
        } else {
            authFailStreak = 0;
        }
        if (authFailStreak >= 3) {
            maybeReprovisionKey();
            saveLinkState("failed", 0, "车机拒绝认证（" + err + "），已尝试重新下发钥匙，60 秒后重试");
            return 60_000L;
        }
        long delay = PROBE_BACKOFF_MS[Math.min(probeBackoffIdx, PROBE_BACKOFF_MS.length - 1)];
        probeBackoffIdx++;
        return delay;
    }

    /** 设备是否已解锁：未解锁时 Keystore/钥匙材料不可用，不适合发起认证。 */
    private boolean userUnlocked() {
        try {
            android.os.UserManager um = (android.os.UserManager) getSystemService(Context.USER_SERVICE);
            return um == null || um.isUserUnlocked();
        } catch (Throwable t) {
            return true;
        }
    }

    /** 认证连续被拒时重新从云端下发钥匙（每小时最多一次，避免频繁请求）。 */
    private void maybeReprovisionKey() {
        long now = System.currentTimeMillis();
        if (now - lastReprovisionAt < 3_600_000L) return;
        lastReprovisionAt = now;
        final Context app = getApplicationContext();
        appendLinkEvent("车机拒绝认证，尝试重新下发数字钥匙");
        com.changan.carctrl.SxTask.run("carctrl-key-recover", () -> {
            try {
                org.json.JSONObject r = BleBridge.ensureKey(app, true);
                boolean ok = r != null && r.optBoolean("ok");
                appendLinkEvent("钥匙重新下发：" + (ok ? "成功" : ("失败 " + (r == null ? "" : r.optString("msg", "")))));
            } catch (Throwable t) {
                appendLinkEvent("钥匙重新下发异常 " + t);
            }
        });
    }

    /**
     * 取当前车辆锁状态（1 已上锁 / 0 已解锁 / -1 未知）。
     * 优先用 {@link #LOCK_STATE_TTL_MS} 内的缓存，过期才请求云端车况；
     * 请求失败也记时间戳，避免车况接口异常时每轮扫描都去唤醒车机。
     */
    private int lockStateNow(long now) {
        SharedPreferences sp = prefs();
        long at = sp.getLong(PREF_LOCK_STATE_AT, 0L);
        int cached = sp.getInt(PREF_LOCK_STATE, -1);
        if (at > 0L && now - at < LOCK_STATE_TTL_MS) return cached;
        int state = -1;
        try {
            com.changan.carctrl.ApiBridge api = new com.changan.carctrl.ApiBridge(this, 8000);
            JSONObject out = new JSONObject(api.dispatch("status", new JSONObject()));
            JSONObject car = out.optJSONObject("carStatus");
            if (car != null && car.length() > 0) state = isLocked(car) ? 1 : 0;
            SxLog.i(TAG, "锁状态查询 locked=" + state + " " + com.changan.carctrl.CarState.brief(car));
        } catch (Throwable t) {
            SxLog.w(TAG, "锁状态查询失败", t);
        }
        sp.edit().putInt(PREF_LOCK_STATE, state).putLong(PREF_LOCK_STATE_AT, now).apply();
        return state;
    }

    /**
     * 取当前发动机状态（1 运行 / 0 熄火 / -1 未知）。
     * 发动机运行中绝不下发解锁，也绝不下发上锁——这是最高优先级的一道闸。
     * 与锁状态共用同一份 {@link #LOCK_STATE_TTL_MS} 缓存窗口，避免每轮都打云端。
     */
    private int engineStateNow(long now) {
        SharedPreferences sp = prefs();
        long at = sp.getLong(PREF_ENGINE_STATE_AT, 0L);
        int cached = sp.getInt(PREF_ENGINE_STATE, -1);
        if (at > 0L && now - at < LOCK_STATE_TTL_MS) return cached;
        int state = -1;
        try {
            com.changan.carctrl.ApiBridge api = new com.changan.carctrl.ApiBridge(this, 8000);
            JSONObject out = new JSONObject(api.dispatch("status", new JSONObject()));
            JSONObject car = out.optJSONObject("carStatus");
            if (car != null && car.length() > 0) state = com.changan.carctrl.CarState.engineState(car);
            SxLog.i(TAG, "发动机状态查询 engine=" + state);
        } catch (Throwable t) {
            SxLog.w(TAG, "发动机状态查询失败", t);
        }
        sp.edit().putInt(PREF_ENGINE_STATE, state).putLong(PREF_ENGINE_STATE_AT, now).apply();
        return state;
    }

    /** 记一次「确认车在场」：任何一次链路建立或有 RSSI 读数都要刷新，离车兜底判定全靠它。 */
    private void noteSeen(long now) {
        prefs().edit().putLong(PREF_LAST_SEEN, now).apply();
    }

    /**
     * 离车兜底判定（多信号交叉，不只看 GATT 断开）：
     * 条件 = 开关已开 + 当前未保持链路 + 距最后一次确认在场 ≥ {@link #LINK_AWAY_MS}。
     * 这样即使 WiFi 省电分支、控车让路分支提前 return，或者 GATT 假死不断开，也一定会走到上锁判定。
     */
    private void awayGate(long now, BleEngine engine, boolean lockEnabled) {
        if (!lockEnabled) return;
        // 只有「链路在 + 信号还够强」才算人在车旁；链路挂着但信号极弱（GATT 假死）要照样判离车
        boolean linkedStrong = engine != null && engine.isLinked()
                && lastLinkRssi != Integer.MIN_VALUE && lastLinkRssi >= LINK_WEAK_RSSI;
        if (linkedStrong) return;
        long lastSeen = prefs().getLong(PREF_LAST_SEEN, 0L);
        if (lastSeen <= 0L || now - lastSeen < LINK_AWAY_MS) return;
        boolean ghost = engine != null && engine.isLinked();
        maybeAutoLock(now, (ghost ? "链路未断但信号已弱到不可用，视为离车 " : "距最后一次确认在场 ")
                + ((now - lastSeen) / 1000) + " 秒");
    }

    /** 记录一次「已解锁」判定：车被重新上锁或真正下发过一次解锁后要清零。 */
    private void noteUnlockSkipped(long now, int rssi, double dist) {
        SharedPreferences sp = prefs();
        int skips = sp.getInt(PREF_UNLOCK_SKIP, 0) + 1;
        sp.edit().putInt(PREF_UNLOCK_SKIP, skips)
                .putLong(PREF_LAST_UNLOCK, now)   // 顺延冷却，下一轮先不查也不再刷
                .apply();
        saveState(now, rssi, dist, "车辆已解锁 · " + BleScanner.describe(dist) + "，不再重复下发解锁");
        appendLinkEvent("跳过解锁：车辆已处于解锁状态 rssi=" + rssi + "（连续 " + skips + " 次）");
    }

    /**
     * 跟踪链路期间的锁态变化：观察「0 已解锁 → 1 已上锁」即判定为用户在近处手动锁车，
     * 进入 {@link #MANUAL_LOCK_SILENCE_MS} 静默期，冷却到期也不会再自动解锁。
     * 车重新解锁（锁态回到 0）时立即解除静默。
     */
    private void trackLockState(long now) {
        SharedPreferences sp = prefs();
        int st = lockStateNow(now);              // 有 LOCK_STATE_TTL_MS 缓存，不会每轮都打云端
        int prev = sp.getInt(PREF_LOCK_SEEN, -1);
        if (st == 0) {
            if (sp.getLong(PREF_MANUAL_LOCK, 0L) > 0L) appendLinkEvent("车辆已解锁，解除手动锁车静默");
            sp.edit().putInt(PREF_LOCK_SEEN, 0).putLong(PREF_MANUAL_LOCK, 0L).apply();
        } else if (st == 1) {
            if (prev == 0) {
                sp.edit().putLong(PREF_MANUAL_LOCK, now).putLong(PREF_LAST_UNLOCK, now).apply();
                appendLinkEvent("检测到近处手动上锁，进入 " + (MANUAL_LOCK_SILENCE_MS / 60000) + " 分钟自动解锁静默");
            }
            sp.edit().putInt(PREF_LOCK_SEEN, 1).apply();
        }
    }

    /** 是否处于「近处手动上锁」静默期（静默期结束后自动失效）。 */
    private boolean manualLockSilenced(long now) {
        SharedPreferences sp = prefs();
        long at = sp.getLong(PREF_MANUAL_LOCK, 0L);
        if (at <= 0L) return false;
        if (now - at >= MANUAL_LOCK_SILENCE_MS) {
            sp.edit().putLong(PREF_MANUAL_LOCK, 0L).apply();
            return false;
        }
        return true;
    }

    /** 下发解锁前的最后一道闸：车已解锁且人就在解锁距离内 → true（本轮绝不下发）。 */
    private boolean alreadyUnlockedNearby(long now, int rssi, double dist) {
        if (lockStateNow(now) != 0) return false;
        noteUnlockSkipped(now, rssi, dist);
        return true;
    }

    /** 已连上链路时的处理：距离判定 → 持续 N 秒 → 会话续期 → 下发解锁。 */
    private void handleLinkedRssi(BleEngine engine, int rssi, boolean nearEnabled) {
        long now = System.currentTimeMillis();
        double dist = BleScanner.distanceMeters(rssi);
        if (!nearEnabled) return;
        if (rssi < BleScanner.NEAR_RSSI) {
            nearSince = 0L;
            saveState(now, rssi, dist, "链路保持中 · " + BleScanner.describe(dist) + "，未到解锁距离");
            return;
        }
        if (nearSince == 0L) {
            nearSince = now;
            saveState(now, rssi, dist, "已接近 · " + BleScanner.describe(dist)
                    + "，持续 " + (LINK_NEAR_HOLD_MS / 1000) + " 秒后解锁");
            return;
        }
        if (now - nearSince < LINK_NEAR_HOLD_MS) return;
        SharedPreferences sp = prefs();
        long cooldown = sp.getInt(PREF_UNLOCK_SKIP, 0) >= 2 ? UNLOCK_SKIP_COOLDOWN_MS : UNLOCK_COOLDOWN_MS;
        if (now - sp.getLong(PREF_LAST_UNLOCK, 0L) < cooldown) {
            saveState(now, rssi, dist, "已在近处 · " + BleScanner.describe(dist) + "，" + (cooldown / 60000) + " 分钟内不重复解锁");
            return;
        }
        // 发动机运行中：一律不自动解锁（行驶中贴近车机、临时下车不熄火等场景都不该触发）
        if (engineStateNow(now) == com.changan.carctrl.CarState.ENGINE_ON) {
            nearSince = 0L;
            saveState(now, rssi, dist, "发动机运行中 · " + BleScanner.describe(dist) + "，不执行自动解锁");
            return;
        }
        // 车已解锁且手机已在解锁距离内：人就在车边/车里，绝不能重复下发解锁
        trackLockState(now);
        if (manualLockSilenced(now)) {
            saveState(now, rssi, dist, "车内已手动锁车 · " + BleScanner.describe(dist) + "，静默期内不自动解锁");
            return;
        }
        if (alreadyUnlockedNearby(now, rssi, dist)) return;
        DigitalKeyMaterial m = autoKey();
        if (m == null) return;
        // 不预认证：链路在就直接下发；车机若因会话过期拒绝，execute 内部会原地补认证后重发
        engine.setTargetMac(engine.learnedMac());
        engine.updateRssi(rssi);
        boolean ok = engine.execute(m, BleEngine.Command.UNLOCK);
        nearSince = 0L;
        if (ok) {
            sp.edit().putLong(PREF_LAST_UNLOCK, now).putInt(PREF_UNLOCK_SKIP, 0)
                    .putInt(PREF_LOCK_STATE, 0).putLong(PREF_LOCK_STATE_AT, now)
                    .putLong(PREF_MANUAL_LOCK, 0L).putInt(PREF_LOCK_SEEN, 0).apply();
            saveState(now, rssi, dist, "已自动解锁（长效连接）");
            appendLinkEvent("自动解锁成功 rssi=" + rssi);
        } else {
            saveState(now, rssi, dist, "自动解锁未确认：" + engine.lastError());
            appendLinkEvent("自动解锁失败 " + engine.lastError());
        }
    }

    private void onLinkLost(long now, String reason) {
        SharedPreferences sp = prefs();
        if (linkUpAt > 0L) {
            sp.edit().putInt(PREF_LINK_DROPS, sp.getInt(PREF_LINK_DROPS, 0) + 1).apply();
            appendLinkEvent("链路断开（保持 " + ((now - linkUpAt) / 1000) + "s）：" + reason);
            linkUpAt = 0L;
        }
        if (linkLostAt == 0L) linkLostAt = now;
        lastLinkRssi = Integer.MIN_VALUE;
        try { BleBridge.sharedEngine(this).release(); } catch (Throwable ignored) { SxLog.quiet("NearUnlockService", ignored); }
        nearSince = 0L;
        saveLinkState("probing", 0, reason == null || reason.isEmpty() ? "未连接，等待重试" : reason);
        if (sp.getBoolean(PREF_AUTO_LOCK, false) && now - linkLostAt >= LINK_AWAY_MS) {
            maybeAutoLock(now, "长效连接已断开");
        }
    }

    /** 取当前可用钥匙（缺失/到期时自动云端补下载）。 */
    private DigitalKeyMaterial autoKey() {
        try {
            DigitalKeyRepository repo = new DigitalKeyRepository(this);
            DigitalKeyMaterial m = repo.get();
            if (m != null && m.isValid() && !repo.isExpired()) return m;
            JSONObject ek = BleBridge.ensureKey(this, false);
            if (!ek.optBoolean("ok", false)) return null;
            m = repo.get();
            return (m != null && m.isValid()) ? m : null;
        } catch (Throwable t) {
            SxLog.w(TAG, "autoKey failed", t);
            return null;
        }
    }

    private void saveLinkState(String state, int rssi, String msg) {
        SharedPreferences.Editor ed = prefs().edit()
                .putString(PREF_LINK_STATE, state)
                .putLong(PREF_LINK_AT, System.currentTimeMillis());
        if (rssi != 0) ed.putInt(PREF_LINK_RSSI, rssi);
        if (msg != null) ed.putString(PREF_LINK_MSG, msg);
        ed.apply();
        if ("linked".equals(state) && rssi != 0) {
            // RSSI 量化到 5dBm 一档：否则每 2 秒 ±1dBm 抖动都会重建一次通知，白耗电还闪
            int q = Math.round(rssi / 5f) * 5;
            updateNotification("长效连接 · 约 " + q + " dBm",
                    BleScanner.describe(BleScanner.distanceMeters(rssi)) + (msg == null ? "" : " · " + msg));
        } else if ("probing".equals(state)) {
            updateNotification("长效连接：正在探测车辆", msg == null ? "" : msg);
        } else if ("paused".equals(state)) {
            updateNotification("长效连接已暂停", msg == null ? "" : msg);
        }
    }

    private void updateNotification(String title, String text) {
        String key = title + "|" + text;
        if (key.equals(lastNotifText)) return;
        lastNotifText = key;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildNotification(title, text));
        } catch (Throwable ignored) { SxLog.quiet("NearUnlockService", ignored); }
    }

    private void appendLinkEvent(String e) {
        try {
            SharedPreferences sp = prefs();
            String ts = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA)
                    .format(new java.util.Date());
            String line = ts + "  " + e;
            String[] old = sp.getString(PREF_LINK_EVENTS, "").split("\n");
            StringBuilder sb = new StringBuilder();
            int start = Math.max(0, old.length - 40);
            for (int i = start; i < old.length; i++) {
                if (!old[i].isEmpty()) sb.append(old[i]).append('\n');
            }
            sb.append(line);
            sp.edit().putString(PREF_LINK_EVENTS, sb.toString()).apply();
            SxLog.i(TAG, line);
        } catch (Throwable ignored) { SxLog.quiet("NearUnlockService", ignored); }
    }

    /** 供页面/诊断接口读取的长效连接状态。 */
    public static JSONObject linkStatus(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences("dk_vkey", Context.MODE_PRIVATE);
        JSONObject o = new JSONObject();
        try {
            o.put("enabled", sp.getBoolean(PREF_ENABLED, false));
            o.put("autoLock", sp.getBoolean(PREF_AUTO_LOCK, false));
            o.put("state", sp.getString(PREF_LINK_STATE, "idle"));
            o.put("at", sp.getLong(PREF_LINK_AT, 0L));
            o.put("rssi", sp.getInt(PREF_LINK_RSSI, 0));
            o.put("msg", sp.getString(PREF_LINK_MSG, ""));
            o.put("since", sp.getLong(PREF_LINK_SINCE, 0L));
            o.put("connects", sp.getInt(PREF_LINK_CONNECTS, 0));
            o.put("drops", sp.getInt(PREF_LINK_DROPS, 0));
            o.put("mac", String.valueOf(BleScanner.knownMac(ctx)));
            o.put("events", sp.getString(PREF_LINK_EVENTS, ""));
            o.put("intervalSec", intervalSec(ctx));
            o.put("lockState", sp.getInt(PREF_LOCK_STATE, -1));
            o.put("lockStateAt", sp.getLong(PREF_LOCK_STATE_AT, 0L));
            o.put("unlockSkips", sp.getInt(PREF_UNLOCK_SKIP, 0));
            BleEngine engine = BleBridge.sharedEngine(ctx);
            o.put("engine", engine.state());
            o.put("backend", engine.backendLabel());
        } catch (Throwable ignored) { SxLog.quiet("NearUnlockService", ignored); }
        return o;
    }

    private void checkOnce() {
        SharedPreferences sp = prefs();
        final boolean nearEnabled = sp.getBoolean(PREF_ENABLED, false);
        final boolean lockEnabled = sp.getBoolean(PREF_AUTO_LOCK, false);
        if (!nearEnabled && !lockEnabled) {
            // 两个开关都关：彻底停后台，绝不自动重新运行
            loopIntervalSec = 0;
            shutdown();
            BleBackgroundScan.stop(this);
            cancelAlarms(this);
            stopForeground(true);
            stopSelf();
            return;
        }
        long now = System.currentTimeMillis();
        try {
            if (!BlePermissions.hasAll(this) || !BlePermissions.adapterEnabled(this)) {
                saveState(now, 0, -1, "权限或蓝牙未就绪");
                if (lockEnabled) maybeAutoLock(now, "权限或蓝牙未就绪");
                return;
            }
            DigitalKeyMaterial m = null;
            if (nearEnabled) {
                DigitalKeyRepository repo = new DigitalKeyRepository(this);
                m = repo.get();
                if (m == null || !m.isValid() || repo.isExpired()) {
                    // 钥匙缺失/到期：自动云端下载安装后再解锁
                    JSONObject ek = BleBridge.ensureKey(this, false);
                    if (!ek.optBoolean("ok", false)) {
                        saveState(now, 0, -1, "钥匙缺失/到期，自动下载失败：" + ek.optString("msg", "未知"));
                        return;
                    }
                    m = repo.get();
                }
                if (m == null) {
                    saveState(now, 0, -1, "未安装数字钥匙");
                    return;
                }
            }
            BleEngine engine = BleBridge.sharedEngine(this);
            // 手动控车/建链正在进行时，后台扫描避让：避免同时 startScan 抢占 GATT 建链或触发 MIUI 扫描限制
            if (engine.isBusy()) {
                SxLog.i(TAG, "engine 正在建链/控车，本轮后台扫描跳过");
                return;
            }
            long sec = intervalSec(this);
            // 恢复 v4.7.2 实测可用流程：每轮 3.5 秒全占空比扫描 → pickVehicle（已记住 MAC / 车机 OUI /
            // 服务 UUID / 名称 / RSSI）→ 按本轮最新 RSSI 判定距离 → App 主动直连控车。
            // 每轮都重新扫描，RSSI/距离始终是本轮实时值（不会停留在旧的 30 米）。
            // 已自动绑定过车辆 → 用精确 MAC 硬件过滤扫描（与官方 App 同款，MIUI 灭屏/后台可用）；
            // 尚未绑定 → 自动发现一轮（无过滤 + 服务UUID过滤 + OUI 打分），发现后认证成功自动绑定。
            List<String> learned = BleScanner.knownMacs(this);
            List<BleScanner.Hit> hits = learned.isEmpty()
                    ? BleScanner.discoverVehicles(this, 2500L, s -> SxLog.i(TAG, s))
                    : BleScanner.scanByMacs(this, learned, 3500L, s -> SxLog.i(TAG, s));
            BleScanner.Hit hit = BleScanner.pickVehicle(this, hits);
            if (hit == null) {
                if (engine.isConnected()) engine.release();
                SxLog.i(TAG, "本轮扫描未发现车辆广播");
                // 人离开车辆：清掉「近处手动上锁」标记，下次靠近按正常流程判定
                sp.edit().putInt(PREF_LOCK_SEEN, -1).putLong(PREF_MANUAL_LOCK, 0L).apply();
                saveState(now, 0, -1, "附近未发现车辆（" + sec + " 秒后扫描重连）");
                maybeAutoLock(now, "蓝牙断开/超出范围");
                return;
            }
            if (!nearEnabled) return; // 只开离车自动上锁时，车在近处无需解锁
            double dist = BleScanner.distanceMeters(hit.rssi);
            SxLog.i(TAG, "发现 " + hit.address + " RSSI=" + hit.rssi + " " + BleScanner.describe(dist));
            if (hit.rssi < BleScanner.NEAR_RSSI) {
                if (engine.isConnected()) engine.release();
                // 判定为「不在车边」：清掉近处手动上锁标记
                sp.edit().putInt(PREF_LOCK_SEEN, -1).putLong(PREF_MANUAL_LOCK, 0L).apply();
                saveState(now, hit.rssi, dist, "距离较远，未解锁（" + BleScanner.describe(dist) + " · RSSI " + hit.rssi + "）");
                maybeAutoLock(now, "距离较远");
                return;
            }
            long lastUnlock = sp.getLong(PREF_LAST_UNLOCK, 0L);
            long cooldown = sp.getInt(PREF_UNLOCK_SKIP, 0) >= 2 ? UNLOCK_SKIP_COOLDOWN_MS : UNLOCK_COOLDOWN_MS;
            if (now - lastUnlock < cooldown) {
                saveState(now, hit.rssi, dist, "已在近处（" + BleScanner.describe(dist) + " · RSSI " + hit.rssi + "），" + (cooldown / 60000) + " 分钟内不重复解锁");
                return;
            }
            // 发动机运行中：不下发自动解锁
            if (engineStateNow(now) == com.changan.carctrl.CarState.ENGINE_ON) {
                saveState(now, hit.rssi, dist, "发动机运行中，不执行自动解锁");
                return;
            }
            // 车已解锁且手机已在解锁距离内：人就在车边/车里，绝不在每轮扫描里重复下发解锁
            trackLockState(now);
            if (manualLockSilenced(now)) {
                saveState(now, hit.rssi, dist, "车内已手动锁车（" + BleScanner.describe(dist) + "），静默期内不自动解锁");
                return;
            }
            if (alreadyUnlockedNearby(now, hit.rssi, dist)) return;
            engine.setTargetMac(hit.address);
            engine.updateRssi(hit.rssi);
            boolean ok = engine.execute(m, BleEngine.Command.UNLOCK);
            int rssi = engine.lastRssi();
            double d = engine.lastDistance() >= 0 ? engine.lastDistance() : dist;
            if (ok) {
                sp.edit().putLong(PREF_LAST_UNLOCK, now).putInt(PREF_UNLOCK_SKIP, 0)
                        .putInt(PREF_LOCK_STATE, 0).putLong(PREF_LOCK_STATE_AT, now)
                        .putLong(PREF_MANUAL_LOCK, 0L).putInt(PREF_LOCK_SEEN, 0).apply();
                saveState(now, rssi, d, "已自动解锁");
                SxLog.i(TAG, "近车自动解锁成功 rssi=" + rssi + " " + BleScanner.describe(d));
            } else {
                String err = engine.lastTimeout() ? "自动解锁超时已阻断，" + sec + " 秒后重试"
                        : "自动解锁失败：车辆未确认，" + sec + " 秒后重试";
                saveState(now, rssi, d, err);
                SxLog.w(TAG, err);
            }
        } catch (Throwable t) {
            saveState(now, 0, -1, "检测异常：" + t);
            SxLog.e(TAG, "checkOnce failed", t);
        }
    }

    /**
     * 蓝牙断开 / 离车后自动上锁：先经云端读车况，确认「熄火 + 未落锁」才网络下发 LockDoor。
     * 10 分钟冷却，避免云端异常时反复下发指令。
     */
    private void maybeAutoLock(long now, String reason) {
        SharedPreferences sp = prefs();
        if (!sp.getBoolean(PREF_AUTO_LOCK, false)) return;
        if (now - sp.getLong(PREF_LAST_AUTO_LOCK, 0L) < AUTO_LOCK_COOLDOWN_MS) return;
        // 上一轮判定为「无需上锁/无法判定」后 2 分钟内不再请求云端车况，避免车远离后每轮轮询耗电
        if (now - sp.getLong(PREF_AUTO_LOCK_SKIP, 0L) < AUTO_LOCK_RECHECK_MS) return;
        try {
            com.changan.carctrl.ApiBridge api = new com.changan.carctrl.ApiBridge(this, 8000);
            JSONObject out = new JSONObject(api.dispatch("status", new JSONObject()));
            JSONObject car = out.optJSONObject("carStatus");
            if (car == null || car.length() == 0) {
                sp.edit().putLong(PREF_AUTO_LOCK_SKIP, now).apply();
                saveAutoLockState(now, "车况获取失败，跳过自动上锁");
                return;
            }
            int engState = com.changan.carctrl.CarState.engineState(car);
            boolean locked = isLocked(car);
            // 顺手刷新锁状态缓存：已落锁则清零「跳过解锁」计数，下次靠近能立即解锁
            sp.edit().putInt(PREF_LOCK_STATE, locked ? 1 : 0).putLong(PREF_LOCK_STATE_AT, now)
                    .putInt(PREF_UNLOCK_SKIP, locked ? 0 : sp.getInt(PREF_UNLOCK_SKIP, 0)).apply();
            SxLog.i(TAG, "autoLock 车况判定 engine=" + engState + " locked=" + locked
                    + " " + com.changan.carctrl.CarState.brief(car));
            if (engState == com.changan.carctrl.CarState.ENGINE_ON) {
                sp.edit().putLong(PREF_AUTO_LOCK_SKIP, now).apply();
                saveAutoLockState(now, "发动机运行中，跳过自动上锁");
                return;
            }
            if (engState != com.changan.carctrl.CarState.ENGINE_OFF) {
                // 无法确认熄火（车况字段缺失/异常）：宁可不锁，绝不在行驶中误锁
                sp.edit().putLong(PREF_AUTO_LOCK_SKIP, now).apply();
                saveAutoLockState(now, "无法确认已熄火，跳过自动上锁");
                return;
            }
            if (locked) {
                sp.edit().putLong(PREF_AUTO_LOCK_SKIP, now).apply();
                saveAutoLockState(now, "车辆已落锁，无需处理");
                return;
            }
            // skipIfLocked：下发最后关口再复核一次实时车况，已落锁直接跳过，杜绝重复下发
            JSONObject lockReq = new JSONObject().put("cmd", "LockDoor").put("skipIfLocked", true);
            JSONObject raw = new JSONObject(api.dispatch("control", lockReq));
            boolean ok = raw.optBoolean("ok", false) && !raw.optBoolean("timeout", false);
            if (ok) {
                // 成功：正常长冷却，10 分钟内不重复下发
                sp.edit().putLong(PREF_LAST_AUTO_LOCK, now)
                        .putInt(PREF_LOCK_STATE, 1).putLong(PREF_LOCK_STATE_AT, now)
                        .putInt(PREF_UNLOCK_SKIP, 0).apply();
            } else {
                // 失败：把冷却起点往回拨，60 秒后立刻可重试。
                // 绝不沿用成功场景的长冷却——一次失败就锁死十分钟，等于这段时间彻底不锁。
                sp.edit().putLong(PREF_LAST_AUTO_LOCK, now - AUTO_LOCK_COOLDOWN_MS + AUTO_LOCK_RETRY_MS).apply();
            }
            saveAutoLockState(now, ok ? "熄火未落锁，已自动网络上锁"
                    : ("自动上锁失败：" + raw.optString("msg", "车辆未响应")));
            SxLog.i(TAG, "auto lock " + (ok ? "ok" : "failed") + " (" + reason + ")");
        } catch (Throwable t) {
            saveAutoLockState(now, "自动上锁异常：" + t);
            SxLog.w(TAG, "maybeAutoLock failed", t);
        }
    }

    /** 落锁判定：统一委托 CarState.locked（锁状态判定只保留一份实现）。 */
    private static boolean isLocked(JSONObject car) {
        return com.changan.carctrl.CarState.locked(car);
    }

    private static double num(JSONObject o, String... keys) {
        for (String k : keys) {
            Object v = o.opt(k);
            if (v instanceof Number) return ((Number) v).doubleValue();
            if (v instanceof String && !((String) v).isEmpty()) {
                try { return Double.parseDouble((String) v); } catch (Exception ignored) { SxLog.quiet("NearUnlockService", ignored); }
            }
        }
        return -1;
    }

    private static String str(JSONObject o, String... keys) {
        for (String k : keys) {
            Object v = o.opt(k);
            if (v == null || v == JSONObject.NULL) continue;
            String s = String.valueOf(v).trim();
            if (!s.isEmpty() && !"null".equalsIgnoreCase(s)) return s;
        }
        return "";
    }

    private void saveAutoLockState(long at, String msg) {
        prefs().edit()
                .putLong(PREF_AUTO_LOCK_AT, at)
                .putString(PREF_AUTO_LOCK_MSG, msg)
                .apply();
    }

    private void saveState(long at, int rssi, double dist, String msg) {
        prefs().edit()
                .putLong(PREF_AT, at)
                .putInt(PREF_RSSI, rssi)
                .putFloat(PREF_DIST, (float) dist)
                .putString(PREF_MSG, msg)
                .apply();
        String distText = dist >= 0 ? String.format(Locale.CHINA, "%.0f", dist) + "米" : "距离未知";
        updateNotification("近车自动解锁 · " + distText, msg);
    }

    @Override
    public void onDestroy() {
        loopIntervalSec = 0;
        shutdown();
        BleBackgroundScan.stop(this);
        // 开关还开着：排一次守护闹钟，力求被系统回收后自己回来；两个都关才真正撤掉所有后台
        boolean stillOn = prefs().getBoolean(PREF_ENABLED, false) || prefs().getBoolean(PREF_AUTO_LOCK, false);
        if (stillOn && !stopRequested) scheduleGuard(this);
        else cancelAlarms(this);
        try {
            com.changan.carctrl.BleBridge.sharedEngine(this).release();
        } catch (Throwable ignored) { SxLog.quiet("NearUnlockService", ignored); }
        super.onDestroy();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        SxLog.i(TAG, "onTaskRemoved（最近任务划掉）：应用直连模式不自启恢复");
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
