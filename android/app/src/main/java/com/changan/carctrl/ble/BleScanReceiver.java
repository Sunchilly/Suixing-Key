package com.changan.carctrl.ble;

import com.changan.carctrl.SxLog;

import android.bluetooth.le.ScanResult;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import java.util.List;

/**
 * 系统级静默扫描命中车辆后的接收器。
 * 被 PendingIntent 拉起（进程可能刚被系统重建），只做两件轻量事：
 *  1) 记录 MAC/RSSI 到偏好；
 *  2) 唤醒 NearUnlockService 走一次近车判定（含点火拦截）。
 * 不在 receiver 里做建链/认证等重活，避免 ANR 与系统广播超时。
 */
public final class BleScanReceiver extends BroadcastReceiver {
    private static final String TAG = "BleScanReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        // 系统级静默扫描已停用（回退应用直连模式）：不再响应 PendingIntent 扫描广播
        Log.i(TAG, "BleScanReceiver 已停用（应用直连模式），忽略广播");
    }

    // 以下为旧版实现保留注释：v4.9.3 之前由系统 PendingIntent 扫描命中后唤醒服务，现已停用。
    /*
    private void legacyOnReceive(Context context, Intent intent) {
        if (intent == null || !BleBackgroundScan.ACTION_FOUND.equals(intent.getAction())) return;
        Context ctx = context.getApplicationContext();
        // 诊断：打印系统广播携带的 extras 键与类型（不同 ROM 的静默扫描结果格式可能不同）
        try {
            android.os.Bundle ex = intent.getExtras();
            if (ex != null) {
                StringBuilder kb = new StringBuilder();
                for (String k : ex.keySet()) {
                    Object v = ex.get(k);
                    kb.append(k).append(':').append(v == null ? "null" : v.getClass().getSimpleName()).append(' ');
                }
                Log.i(TAG, "onReceive extras=" + kb);
            }
        } catch (Throwable ignored) { SxLog.quiet("BleScanReceiver", ignored); }
        String mac = intent.getStringExtra(BleBackgroundScan.EXTRA_MAC);
        int rssi = intent.getIntExtra(BleBackgroundScan.EXTRA_RSSI, 0);
        if (mac == null || mac.isEmpty() || rssi == 0) {
            // Android 8+ 从 ScanResult 列表里取首个命中项（mac / RSSI 以结果列表为准）
            List<ScanResult> results = intent.getParcelableArrayListExtra(
                    android.bluetooth.le.BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT);
            if (results != null && !results.isEmpty()) {
                ScanResult r = results.get(0);
                if (r != null && r.getDevice() != null) {
                    if (mac == null || mac.isEmpty()) mac = r.getDevice().getAddress();
                    if (rssi == 0) rssi = r.getRssi();
                }
            }
        }
        if (mac == null || mac.isEmpty() || rssi == 0) {
            // 兼容其它 ROM / 低版本：标准 EXTRA_DEVICE + EXTRA_RSSI
            try {
                int r2 = intent.getIntExtra(android.bluetooth.BluetoothDevice.EXTRA_RSSI, 0);
                android.bluetooth.BluetoothDevice dev =
                        intent.getParcelableExtra(android.bluetooth.BluetoothDevice.EXTRA_DEVICE);
                if (dev != null) {
                    if (mac == null || mac.isEmpty()) mac = dev.getAddress();
                    if (rssi == 0) rssi = r2;
                }
            } catch (Throwable ignored) { SxLog.quiet("BleScanReceiver", ignored); }
        }
        if (mac != null && !mac.isEmpty()) {
            try {
                ctx.getSharedPreferences(BleScanner.PREFS, Context.MODE_PRIVATE)
                        .edit().putString(BleScanner.K_SAVED_MAC, mac.toUpperCase(java.util.Locale.ROOT)).apply();
            } catch (Throwable ignored) { SxLog.quiet("BleScanReceiver", ignored); }
            Log.i(TAG, "系统静默扫描发现车辆 " + mac + " RSSI=" + rssi);
        }
        // 两个开关都关时不要唤醒服务（尊重用户"后台完全停止"的要求）
        android.content.SharedPreferences sp = ctx.getSharedPreferences("dk_vkey", Context.MODE_PRIVATE);
        boolean near = sp.getBoolean(NearUnlockService.PREF_ENABLED, false);
        boolean lock = sp.getBoolean(NearUnlockService.PREF_AUTO_LOCK, false);
        if (!near && !lock) return;
        // 把本次车广播命中时间与 RSSI 写入偏好：服务被唤醒后 checkOnce 走「静默扫描命中快路径」，
        // 直接用这个 RSSI 判定距离（近 → 立即解锁），不必再等 2.2 秒扫描，进程刚被重建也能秒级响应。
        try {
            sp.edit()
                    .putLong(NearUnlockService.PREF_BG_HIT_AT, System.currentTimeMillis())
                    .putInt(NearUnlockService.PREF_BG_HIT_RSSI, rssi)
                    .apply();
        } catch (Throwable ignored) { SxLog.quiet("BleScanReceiver", ignored); }
        // 离车复核：每次命中都把闹钟推到「最后一次命中 + 90 秒」；人离开、广播消失后到点检测一次，
        // 未发现车辆即进入离车自动上锁判定（熄火且未落锁才锁）。进程被杀期间也靠这个闹钟醒来上锁。
        try {
            NearUnlockService.scheduleAwayCheck(ctx, NearUnlockService.AWAY_RECHECK_MS);
        } catch (Throwable ignored) { SxLog.quiet("BleScanReceiver", ignored); }
        try {
            // Android 12+ 后台拉起前台服务可能被系统拒绝：失败即走兜底链（系统托管 GATT + 精确闹钟 + 通知）
            if (!NearUnlockService.start(ctx)) NearUnlockService.wakeFallback(ctx);
        } catch (Throwable t) {
            Log.w(TAG, "唤醒近车服务失败 " + t);
            NearUnlockService.wakeFallback(ctx);
        }
    }
    */
}
