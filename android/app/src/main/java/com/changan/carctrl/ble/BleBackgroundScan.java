package com.changan.carctrl.ble;

import com.changan.carctrl.SxLog;

import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * 系统托管的后台扫描（静默扫描）：使用 PendingIntent + MAC 过滤。
 *
 * 与 BleScanner 的 ScanCallback 前台扫描区别：
 *  - ScanCallback：与 App 进程绑定，进程被杀即终止，后台会被系统节流/息屏停扫；
 *  - PendingIntent：扫描任务交给系统蓝牙栈统一调度，即使 App 进程被回收，
 *    只要车辆广播命中过滤条件，系统就会拉起 BleScanReceiver 唤醒我们（真正省电的静默扫描）。
 *
 * 必须带 ScanFilter：无过滤扫描息屏后系统会停止；这里按「已记住的车辆 MAC」精确过滤，
 * 未记住 MAC 时退化为 OUI 前缀无法直接用 ScanFilter（仅支持精确地址），
 * 故首次发现仍由前台/服务内短窗口扫描完成，记住 MAC 后再交给本类做长期静默扫描。
 */
public final class BleBackgroundScan {
    private static final String TAG = "BleBgScan";

    public static final String ACTION_FOUND = "com.changan.carctrl.action.BLE_FOUND";
    public static final String EXTRA_MAC = "mac";
    public static final String EXTRA_RSSI = "rssi";
    /** 开关偏好：是否在开关开启时同时启用系统级静默扫描（默认开）。 */
    public static final String PREF_BG_SCAN = "auto_bg_scan";

    private BleBackgroundScan() {
    }

    private static PendingIntent pi(Context ctx) {
        Intent it = new Intent(ctx, BleScanReceiver.class).setAction(ACTION_FOUND);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx.getApplicationContext(), 1001, it, flags);
    }

    /** 已记住的车辆 MAC（无则 null）。 */
    public static String savedMac(Context ctx) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(BleScanner.PREFS, Context.MODE_PRIVATE);
            String mac = sp.getString(BleScanner.K_SAVED_MAC, "");
            // 不写死默认车辆地址：未记住时返回 null（首次发现仍由应用内扫描 + 车机协议校验后学习）
            return BleScanner.isValidMac(mac) ? mac.toUpperCase(java.util.Locale.ROOT) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 系统级静默扫描已停用：回退为应用内直连模式，不再向系统蓝牙栈注册 PendingIntent 扫描。
     * 保留入口仅用于兼容旧调用。
     */
    public static boolean start(Context ctx) {
        Log.i(TAG, "系统级静默扫描已停用（回退应用直连模式）");
        return false;
    }

    /** 仅用于取消旧版本遗留的系统 PendingIntent 扫描注册，不再启动任何系统扫描。 */
    public static void stop(Context ctx) {
        try {
            BluetoothManager bm = (BluetoothManager) ctx.getApplicationContext()
                    .getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
            BluetoothLeScanner scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
            if (scanner != null) scanner.stopScan(pi(ctx));
        } catch (Throwable ignored) { SxLog.quiet("BleBackgroundScan", ignored); }
    }

    public static boolean enabled(Context ctx) {
        return false;
    }
}
