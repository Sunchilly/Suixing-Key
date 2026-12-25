package com.changan.carctrl;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.RemoteViews;

/**
 * 桌面小组件 · 样式四「空调控制」：
 * 显示车内温度 / 车外温度 / 设定温度与空调开关状态，
 * 按钮直接降温、升温、开/关空调（OpenAir / CloseAir，官方参数）。
 */
public class WidgetAcProvider extends AppWidgetProvider {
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
        SharedPreferences.Editor ed = context.getSharedPreferences(WidgetLogic.PREFS, Context.MODE_PRIVATE).edit();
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
            WidgetLogic.refreshStatus(ctx, WidgetAcProvider.class, WidgetLogic.goAsyncSafely(this));
        } else if (WidgetLogic.ACTION_AC_CMD.equals(action)) {
            WidgetLogic.handleAcCmd(ctx, intent, WidgetLogic.goAsyncSafely(this), WidgetAcProvider.class);
        }
    }

    static void render(Context ctx, AppWidgetManager mgr, int widgetId) {
        try {
            RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget_ac);
            SharedPreferences sp = ctx.getSharedPreferences(WidgetLogic.PREFS, Context.MODE_PRIVATE);
            boolean on = sp.getBoolean(WidgetLogic.K_AC_ON, false);   // 与车况同步写入的 w_ac_on 一致
            String inT = WidgetLogic.def(WidgetLogic.cached(ctx, WidgetLogic.K_IN_TEMP));
            String outT = WidgetLogic.def(WidgetLogic.cached(ctx, WidgetLogic.K_OUT_TEMP));
            String setT = sp.getInt("ac_temp", 24) + "°C";
            String cachedSet = WidgetLogic.cached(ctx, WidgetLogic.K_AC_SET);
            if (on && cachedSet != null && !cachedSet.isEmpty()) setT = cachedSet + "°C";
            v.setTextViewText(R.id.acw_in, inT.equals("--") ? "--" : inT + "°C");
            v.setTextViewText(R.id.acw_out, outT.equals("--") ? "--" : outT + "°C");
            v.setTextViewText(R.id.acw_set, setT);
            v.setTextViewText(R.id.acw_state, on ? "已开启" : "已关闭");
            v.setTextViewText(R.id.acw_msg, WidgetLogic.statusOf(ctx, widgetId));
            v.setInt(R.id.acw_toggle, "setBackgroundResource", on ? R.drawable.wg_btn_orange : R.drawable.wg_btn_blue);
            v.setTextViewText(R.id.acw_toggle, on ? "关闭空调" : "开启空调");

            v.setOnClickPendingIntent(R.id.acw_minus,
                    WidgetLogic.pi(ctx, WidgetAcProvider.class, widgetId, 0, WidgetLogic.ACTION_AC_CMD, new int[]{ 0 }));
            v.setOnClickPendingIntent(R.id.acw_plus,
                    WidgetLogic.pi(ctx, WidgetAcProvider.class, widgetId, 1, WidgetLogic.ACTION_AC_CMD, new int[]{ 1 }));
            v.setOnClickPendingIntent(R.id.acw_toggle,
                    WidgetLogic.pi(ctx, WidgetAcProvider.class, widgetId, 2, WidgetLogic.ACTION_AC_CMD, new int[]{ 2 }));
            v.setOnClickPendingIntent(R.id.acw_root,
                    WidgetLogic.pi(ctx, WidgetAcProvider.class, widgetId, 9, WidgetLogic.ACTION_REFRESH, null));
            mgr.updateAppWidget(widgetId, v);
        } catch (Exception e) {
            android.util.Log.e("CarWidget", "render ac failed", e);
        }
    }
}
