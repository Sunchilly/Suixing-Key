package com.changan.carctrl.ble.v2;

import com.changan.carctrl.SxLog;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;


/**
 * 车内启动用的“钥匙在线”前台服务：
 * 持续保持 V2 蓝牙链路 + 心跳，让车端 PEPS 始终认为手机钥匙在车内。
 *
 * 与近车解锁服务独立：那个用于车外自动解锁，这个用于车内一键启动。
 */
public class V2PresenceService extends Service implements V2GattLink.Listener {
    private static final String TAG = "V2Presence";
    public static final String PREF = "v2key";
    public static final String PREF_ENABLED = "presence_enabled";
    private static final String CH = "v2_presence";

    private static volatile V2PresenceService inst;
    private V2GattLink link;
    private Handler main;
    private volatile String state = "idle";
    private volatile String detail = "";
    private volatile String mac = "";
    private int retry;
    private boolean retryScheduled;

    public static void start(Context c) {
        Intent i = new Intent(c, V2PresenceService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) c.startForegroundService(i);
        else c.startService(i);
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, V2PresenceService.class));
    }

    public static boolean enabled(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(PREF_ENABLED, false);
    }

    public static String state(Context c) {
        V2PresenceService s = inst;
        return s == null ? "idle" : s.state;
    }

    public static String detail(Context c) {
        V2PresenceService s = inst;
        return s == null ? "" : s.detail;
    }

    @Override public void onCreate() {
        super.onCreate();
        inst = this;
        main = new Handler(Looper.getMainLooper());
        startForeground(0x2A11, notification("钥匙在线：准备连接"));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        getSharedPreferences(PREF, MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, true).apply();
        connectOnce();
        return START_STICKY;
    }

    @Override public void onDestroy() {
        getSharedPreferences(PREF, MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, false).apply();
        if (link != null) link.close();
        link = null;
        inst = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private void connectOnce() {
        V2KeyMaterial m = V2KeyProvisioner.material(this);
        if (m == null || !m.isComplete()) {
            state = "nokey";
            detail = "尚未下载 V2 车钥匙";
            updateNotification("请先下载车钥匙");
            return;
        }
        String addr = m.bleMac == null ? "" : m.bleMac.trim();
        if (addr.isEmpty()) addr = com.changan.carctrl.ble.BleScanner.knownMac(this);
        if (addr.isEmpty()) {
            state = "nomac";
            detail = "未记住车辆 MAC，请先在蓝牙钥匙页扫描一次";
            updateNotification("等待车辆 MAC");
            retryLater(5000);
            return;
        }
        mac = addr;
        if (link != null) link.close();
        link = new V2GattLink(this, m, this);
        link.connect(addr);
        state = "connecting";
        detail = addr;
    }

    private void retryLater(long ms) {
        if (retryScheduled) return;
        retryScheduled = true;
        main.postDelayed(() -> {
            retryScheduled = false;
            if (enabled(this)) connectOnce();
        }, ms);
    }

    @Override public void onState(String s, String d) {
        state = s;
        detail = d == null ? "" : d;
        main.post(() -> {
            switch (s) {
                case "authed": updateNotification("钥匙在线（车内可启动）"); retry = 0; break;
                case "error":
                case "disconnected":
                case "off":
                case "authfail":
                    updateNotification("连接中断，重试中");
                    retry++;
                    retryLater(Math.min(15000, 2000L * Math.max(1, retry)));
                    break;
                default: updateNotification("钥匙在线：" + s);
            }
        });
    }

    private void updateNotification(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(0x2A11, notification(text));
        } catch (Throwable t) { SxLog.w(TAG, "notify failed", t); }
    }

    private Notification notification(String text) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CH, "蓝牙车钥匙", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
        }
        Intent i = new Intent(this, com.changan.carctrl.ui.NativeMainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(this, 0, i,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CH) : new Notification.Builder(this);
        return b.setContentTitle("随行 · 蓝牙车钥匙")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }
}
