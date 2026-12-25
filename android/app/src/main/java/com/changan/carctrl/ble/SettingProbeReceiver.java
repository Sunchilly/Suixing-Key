package com.changan.carctrl.ble;

import com.changan.carctrl.SxLog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.changan.carctrl.BleBridge;
import com.changan.carctrl.key.DigitalKeyMaterial;
import com.changan.carctrl.key.DigitalKeyRepository;

/**
 * 调试入口：一条广播即可触发「功能设置帧变体探测」。
 *
 * <pre>
 * adb shell am broadcast -a com.changan.carctrl.PROBE_SETTING
 * </pre>
 *
 * 只做建链 + 认证 + 发一帧 + 记录车机应答，不下发任何控车指令、不改动钥匙材料。
 * 每个变体独立重连，避免会话计数器相互污染。
 */
public class SettingProbeReceiver extends BroadcastReceiver {
    public static final String ACTION = "com.changan.carctrl.PROBE_SETTING";
    private static final String TAG = "SettingProbe";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION.equals(intent.getAction())) return;
        final Context app = context.getApplicationContext();
        // 探测会真实建链、消耗车机会话：只在调试模式下响应，正式使用时不接受任何外部触发
        boolean debug = app.getSharedPreferences("carctrl", Context.MODE_PRIVATE)
                .getBoolean("debug_mode", false);
        if (!debug) {
            SxLog.i(TAG, "调试模式未开启，忽略探测指令");
            return;
        }
        SxLog.i(TAG, "收到探测指令，转入后台执行");
        com.changan.carctrl.SxTask.run("setting-probe", new Runnable() {
            @Override
            public void run() {
                try {
                    DigitalKeyMaterial m = new DigitalKeyRepository(app).get();
                    if (m == null) {
                        SxLog.w(TAG, "本机没有钥匙材料，探测取消");
                        return;
                    }
                    BleBridge.sharedEngine(app).probeSettingVariants(m);
                } catch (Throwable t) {
                    SxLog.w(TAG, "探测异常: " + t);
                }
            }
        });
    }
}
