package com.changan.carctrl;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/**
 * 桌面小组件 · 样式三「快捷条」（4×2）：
 * 一排 4 个圆形图标按钮（解锁/锁车/寻车/尾门），点击直发指令，无需打开 APP。
 */
public class WidgetBarProvider extends AppWidgetProvider {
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
        if (WidgetLogic.ACTION_REFRESH.equals(intent.getAction())) {
            WidgetLogic.refreshStatus(context.getApplicationContext(), WidgetBarProvider.class, WidgetLogic.goAsyncSafely(this));
        } else if (WidgetLogic.ACTION_CMD.equals(intent.getAction())) {
            WidgetLogic.handleCmd(context.getApplicationContext(), intent, WidgetLogic.goAsyncSafely(this), WidgetBarProvider.class);

        } else if (WidgetLogic.ACTION_MODE.equals(intent.getAction())) {
            WidgetLogic.toggleMode(context.getApplicationContext(), intent, WidgetLogic.goAsyncSafely(this), WidgetBarProvider.class);
        }
    }

    static void render(Context ctx, AppWidgetManager mgr, int widgetId) {
        try {
            RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget_bar);
            v.setTextViewText(R.id.b_title, WidgetLogic.carNick(ctx));
            v.setTextViewText(R.id.b_status, WidgetLogic.statusOf(ctx, widgetId));
            v.setTextViewText(R.id.b_trunk_label, WidgetLogic.trunkOpen(ctx) ? "关尾门" : "开尾门");
            // 尾门已开时按钮直接显示「关尾门」，点一下就是关，不用猜
            v.setTextViewText(R.id.b_trunk, WidgetLogic.trunkOpen(ctx) ? "关尾门" : "开尾门");
            // 右上角控车通道切换：云端 ⇄ 蓝牙钥匙
            boolean ble = WidgetLogic.bleMode(ctx);
            v.setTextViewText(R.id.b_mode, ble ? "蓝牙 ⇄" : "云端 ⇄");
            v.setTextColor(R.id.b_mode, ble ? 0xFF0A84FF : 0xFF77818F);
            v.setOnClickPendingIntent(R.id.b_mode,
                    WidgetLogic.pi(ctx, WidgetBarProvider.class, widgetId, 8, WidgetLogic.ACTION_MODE, null));
            // 标题与空白区域同样绑刷新，杜绝桌面把空白点击当成「打开应用」
            v.setOnClickPendingIntent(R.id.b_title,
                    WidgetLogic.pi(ctx, WidgetBarProvider.class, widgetId, 9, WidgetLogic.ACTION_REFRESH, null));
            v.setOnClickPendingIntent(R.id.b_root,
                    WidgetLogic.pi(ctx, WidgetBarProvider.class, widgetId, 9, WidgetLogic.ACTION_REFRESH, null));
            // 按钮索引：0 解锁 1 锁车 4 寻车 3 尾门(切换)
            int[] ids = { R.id.b_unlock, R.id.b_lock, R.id.b_find, R.id.b_trunk };
            int[] idxs = { 0, 1, 4, 3 };
            for (int i = 0; i < ids.length; i++) {
                v.setOnClickPendingIntent(ids[i],
                        WidgetLogic.pi(ctx, WidgetBarProvider.class, widgetId, idxs[i],
                                WidgetLogic.ACTION_CMD, new int[]{ idxs[i] }));
            }
            mgr.updateAppWidget(widgetId, v);
        } catch (Exception e) {
            android.util.Log.e("CarWidget", "render bar failed", e);
        }
    }
}
