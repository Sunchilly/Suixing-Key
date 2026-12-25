package com.changan.carctrl;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/**
 * 桌面小组件 · 样式二「迷你圆钮」（2×2）：
 * 中央圆形主按钮（启动/熄火切换，点击直发）+ 油量/续航摘要，点卡片其余区域刷新车况。
 */
public class WidgetMiniProvider extends AppWidgetProvider {
    @Override
    public void onUpdate(Context context, AppWidgetManager mgr, int[] ids) {
        Context app = context.getApplicationContext();
        for (int id : ids) render(app, mgr, id);
        if (ids != null && ids.length > 0) {
            WidgetLogic.refreshAllProvidersStatus(app, null);
            WidgetLogic.scheduleTick(app);
        }
    }

    @Override
    public void onEnabled(Context context) {
        WidgetLogic.scheduleTick(context.getApplicationContext());
    }

    @Override
    public void onDisabled(Context context) {
        Context app = context.getApplicationContext();
        if (!WidgetLogic.hasAnyWidget(app)) WidgetLogic.cancelTick(app);
    }

    @Override
    public void onDeleted(Context context, int[] ids) {
        android.content.SharedPreferences.Editor ed = context.getSharedPreferences(WidgetLogic.PREFS, Context.MODE_PRIVATE).edit();
        for (int id : ids) ed.remove("status_" + id);
        ed.apply();
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (intent == null) return;
        String action = intent.getAction();
        Context ctx = context.getApplicationContext();
        if (WidgetLogic.ACTION_REFRESH.equals(action)) {
            WidgetLogic.refreshStatus(ctx, WidgetMiniProvider.class, WidgetLogic.goAsyncSafely(this));
        } else if (WidgetLogic.ACTION_CMD.equals(action)) {
            WidgetLogic.handleCmd(ctx, intent, WidgetLogic.goAsyncSafely(this), WidgetMiniProvider.class);

        } else if (WidgetLogic.ACTION_MODE.equals(action)) {
            WidgetLogic.toggleMode(ctx, intent, WidgetLogic.goAsyncSafely(this), WidgetMiniProvider.class);
        }
    }

    static void render(Context ctx, AppWidgetManager mgr, int widgetId) {
        try {
            RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget_mini);
            boolean engineOn = ctx.getSharedPreferences(WidgetLogic.PREFS, Context.MODE_PRIVATE).getBoolean("mini_engine_on", false);
            v.setTextViewText(R.id.m_fuel, WidgetLogic.def(WidgetLogic.cached(ctx, WidgetLogic.K_FUEL)));
            v.setTextViewText(R.id.m_range, WidgetLogic.def(WidgetLogic.cached(ctx, WidgetLogic.K_RANGE)));
            v.setTextViewText(R.id.m_title, WidgetLogic.carNick(ctx));
            v.setTextViewText(R.id.m_status, WidgetLogic.statusOf(ctx, widgetId));
            // 右上角控车通道切换：云端 ⇄ 蓝牙钥匙
            boolean ble = WidgetLogic.bleMode(ctx);
            v.setTextViewText(R.id.m_mode, ble ? "蓝牙 ⇄" : "云端 ⇄");
            v.setTextColor(R.id.m_mode, ble ? 0xFF0A84FF : 0xFF77818F);
            v.setOnClickPendingIntent(R.id.m_mode, WidgetLogic.pi(ctx, WidgetMiniProvider.class, widgetId, 8, WidgetLogic.ACTION_MODE, null));

            // 主按钮：启动/熄火切换。已启动→显示"熄火"(idx5)，未启动→显示"启动"(idx2)
            int startIdx = 2, stopIdx = 5;
            v.setViewVisibility(R.id.m_btn, engineOn ? android.view.View.GONE : android.view.View.VISIBLE);
            v.setViewVisibility(R.id.m_btn_stop, engineOn ? android.view.View.VISIBLE : android.view.View.GONE);
            v.setOnClickPendingIntent(R.id.m_btn, WidgetLogic.pi(ctx, WidgetMiniProvider.class, widgetId, startIdx, WidgetLogic.ACTION_CMD, new int[]{ startIdx }));
            v.setOnClickPendingIntent(R.id.m_btn_stop, WidgetLogic.pi(ctx, WidgetMiniProvider.class, widgetId, stopIdx, WidgetLogic.ACTION_CMD, new int[]{ stopIdx }));
            v.setOnClickPendingIntent(R.id.m_root, WidgetLogic.pi(ctx, WidgetMiniProvider.class, widgetId, 9, WidgetLogic.ACTION_REFRESH, null));
            mgr.updateAppWidget(widgetId, v);
        } catch (Exception e) {
            android.util.Log.e("CarWidget", "render mini failed", e);
        }
    }
}
