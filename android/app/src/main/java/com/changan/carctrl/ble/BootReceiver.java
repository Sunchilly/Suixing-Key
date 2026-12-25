package com.changan.carctrl.ble;

import com.changan.carctrl.SxLog;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

/**
 * 开机 / 应用更新后的自启动入口：
 *  - BOOT_COMPLETED（含厂商 QUICKBOOT_POWERON）与 MY_PACKAGE_REPLACED 时检查「近车自动解锁 / 离车自动上锁」开关；
 *  - 只要开关开启就重新拉起 NearUnlockService（BOOT_COMPLETED 属于 Android 12+ 后台启动 FGS 的豁免场景），
 *    让长效连接在重启后自动恢复，不必手动打开 App；
 *  - 开关都关闭时什么都不做（尊重用户「关闭即彻底停止后台」）。
 * 注意：小米/Redmi 需在「自启动管理」中允许本应用自启动，否则系统不会派发开机广播。
 */
public final class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "BootReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !"android.intent.action.QUICKBOOT_POWERON".equals(action)
                && !"com.htc.intent.action.QUICKBOOT_POWERON".equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        Context ctx = context.getApplicationContext();
        // 桌面小组件心跳：重启后系统侧的闹钟会被清空，这里补排一次，卡片才不会停在上次的数据
        try {
            com.changan.carctrl.WidgetLogic.keepAlive(ctx);
        } catch (Throwable t) {
            SxLog.w(TAG, "恢复小组件心跳失败 " + t);
        }
        SharedPreferences sp = ctx.getSharedPreferences("dk_vkey", Context.MODE_PRIVATE);
        boolean near = sp.getBoolean(NearUnlockService.PREF_ENABLED, false);
        boolean lock = sp.getBoolean(NearUnlockService.PREF_AUTO_LOCK, false);
        SxLog.i(TAG, "自启动广播 " + action + " near=" + near + " lock=" + lock);
        try {
            if (ctx.getSharedPreferences("v2key", Context.MODE_PRIVATE)
                    .getBoolean("presence_enabled", false)) {
                com.changan.carctrl.ble.v2.V2PresenceService.start(ctx);
                SxLog.i(TAG, "已恢复 V2 车内钥匙在线服务");
            }
        } catch (Throwable t) {
            SxLog.w(TAG, "恢复 V2 服务失败 " + t);
        }
        if (!near && !lock) return;
        try {
            if (NearUnlockService.start(ctx)) {
                SxLog.i(TAG, "已随开机/更新重新拉起近车服务");
            } else {
                SxLog.w(TAG, "开机拉起前台服务被系统限制（请检查「自启动」与电池白名单）");
            }
        } catch (Throwable t) {
            SxLog.w(TAG, "自启动启动服务失败 " + t);
        }
    }
}
