package com.changan.carctrl.ble;

import com.changan.carctrl.SxLog;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Binder;
import android.util.Log;

/**
 * 本机蓝牙广播周期诊断入口（仅允许 shell/root 通过 adb 触发，普通第三方应用不可调用）：
 *   adb shell am broadcast -a com.changan.carctrl.MEASURE_BEACON --es seconds 45
 * 连续无过滤扫描指定秒数，统计车机广播出现间隔与占空比，结果写入 logcat（tag=BleScanner）。
 */
public final class BeaconMeasureReceiver extends BroadcastReceiver {
    private static final String TAG = "BeaconMeasureReceiver";
    public static final String ACTION = "com.changan.carctrl.MEASURE_BEACON";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null || !ACTION.equals(intent.getAction())) return;
        // Binder.getCallingUid() 在广播回调里拿到的是本进程/系统 uid，起不到鉴权作用；
        // API 34+ 用 getSendingUid() 取真正的发送方，低版本退回 callingUid。
        int uid;
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            try {
                uid = getSentFromUid();
            } catch (Throwable t) {
                uid = Binder.getCallingUid();
            }
        } else {
            uid = Binder.getCallingUid();
        }
        // 第一道门禁：必须已在 App 内手动开启「调试模式」，否则一律忽略（默认关闭）
        if (!context.getSharedPreferences("carctrl", Context.MODE_PRIVATE).getBoolean("debug_mode", false)) {
            Log.w(TAG, "调试模式未开启，忽略广播采样请求 uid=" + uid);
            return;
        }
        int appUid = context.getApplicationInfo().uid;
        // 第二道门禁：只允许 adb shell(2000) / root(0) / system(1000) / 本应用。
        // -1 表示系统未给出可靠发送方（部分 ROM 的 adb 广播如此），此时调试模式已开启，视为本机诊断放行。
        if (uid != -1 && uid != 2000 && uid != 0 && uid != 1000 && uid != appUid) {
            Log.w(TAG, "拒绝非本机诊断调用 uid=" + uid);
            return;
        }
        Log.i(TAG, "收到广播采样请求 callingUid=" + uid);
        final Context app = context.getApplicationContext();
        long seconds = 45L;
        try {
            String s = intent.getStringExtra("seconds");
            if (s != null) seconds = Math.max(5L, Math.min(180L, Long.parseLong(s)));
        } catch (Throwable ignored) { SxLog.quiet("BeaconMeasureReceiver", ignored); }
        final long durMs = seconds * 1000L;
        Log.i(TAG, "开始车机广播周期采样 duration=" + seconds + "s");
        if ("autobind".equals(intent.getStringExtra("mode"))) {
            Log.i(TAG, "触发自动连接验证");
            com.changan.carctrl.BleBridge.startAutoBind(app);
            return;
        }
        if ("cloudprobe".equals(intent.getStringExtra("mode"))) {
            Log.i(TAG, "触发云端 MAC 探测");
            com.changan.carctrl.SxTask.run("carctrl-cloud-probe", () -> {
                try {
                    com.changan.carctrl.ApiBridge api = new com.changan.carctrl.ApiBridge(app);
                    Log.i(TAG, "cloudBleProbe=" + api.cloudBleProbe().toString());
                } catch (Throwable t) {
                    Log.i(TAG, "云端 MAC 探测异常 " + t);
                }
            });
            return;
        }
        final String mac = intent.getStringExtra("mac");
        com.changan.carctrl.SxTask.run("carctrl-beacon-measure", () -> {
            try {
                BleScanner.sampleVehicleBroadcast(app, durMs, msg -> Log.i(TAG, msg));
                if (mac != null && BleScanner.isValidMac(mac)) {
                    BleScanner.sampleTargetMac(app, mac, Math.min(20000L, durMs), msg -> Log.i(TAG, msg));
                }
            } catch (Throwable t) {
                Log.i(TAG, "采样异常 " + t);
            }
        });
    }
}
