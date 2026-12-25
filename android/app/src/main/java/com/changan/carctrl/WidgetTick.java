package com.changan.carctrl;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 小组件周期心跳。
 *
 * 桌面卡片原来自带 updatePeriodMillis=30 分钟，但系统在 Doze（息屏待机）下会推迟甚至跳过这类更新，
 * 加上进程被清掉后没有任何东西把它叫醒，卡片就停在旧数据上，看起来像「死进程」。
 * 这里改用 AlarmManager 的 setAndAllowWhileIdle 每 15 分钟发一次本地广播：
 *  - Doze 下同样会放行（系统允许每 9~15 分钟唤醒一次）；
 *  - 广播会把进程带起来，拉一次车况、写缓存、重绘全部四种样式，用户不需要点开 App；
 *  - 每次心跳结束时重新排下一跳，即使进程被杀，闹钟仍在系统侧存活。
 */
public final class WidgetTick extends BroadcastReceiver {

    static final String ACTION_TICK = "com.changan.carctrl.action.WIDGET_TICK";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) return;
        Context ctx = context.getApplicationContext();
        try {
            if (intent != null && Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
                WidgetLogic.scheduleTick(ctx);
                return;
            }
        } catch (Throwable ignored) { SxLog.quiet("WidgetTick", ignored); }
        // 没有实例时不必浪费一次网络请求，顺手把闹钟撤掉
        if (!WidgetLogic.hasAnyWidget(ctx)) {
            WidgetLogic.cancelTick(ctx);
            return;
        }
        WidgetLogic.refreshAllProvidersStatus(ctx, null);
        WidgetLogic.scheduleTick(ctx);
    }
}
