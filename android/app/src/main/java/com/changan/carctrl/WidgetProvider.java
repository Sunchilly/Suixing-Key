package com.changan.carctrl;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.RemoteViews;

import org.json.JSONObject;

/**
 * 桌面小组件 · 样式一「车况 + 车控」大卡（4×4）：
 * 车况区（油量/续航/里程/电瓶/胎压，点击刷新）+ 5 个控车按钮，点击直达指令。
 * 具体逻辑在 WidgetLogic，三种样式共用。
 */
public class WidgetProvider extends AppWidgetProvider {
    @Override
    public void onUpdate(Context context, AppWidgetManager mgr, int[] ids) {
        Context app = context.getApplicationContext();
        for (int id : ids) render(app, mgr, id);
        if (ids != null && ids.length > 0) {
            // 合并刷新：四种样式共用一次车况请求，避免同屏多卡各拉一次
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
            WidgetLogic.refreshStatus(ctx, WidgetProvider.class, WidgetLogic.goAsyncSafely(this));
        } else if (WidgetLogic.ACTION_CMD.equals(action)) {
            WidgetLogic.handleCmd(ctx, intent, WidgetLogic.goAsyncSafely(this), WidgetProvider.class);

        } else if (WidgetLogic.ACTION_MODE.equals(action)) {
            WidgetLogic.toggleMode(ctx, intent, WidgetLogic.goAsyncSafely(this), WidgetProvider.class);
        }
    }

    /** 供 ApiBridge.status() 前台调用：写缓存 + 刷新全部三种样式 */
    public static void syncFromApp(Context ctx, JSONObject car) {
        WidgetLogic.syncFromApp(ctx, car);
    }

    static void render(Context ctx, AppWidgetManager mgr, int widgetId) {
        try {
            RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.widget_carctrl);
            v.setTextViewText(R.id.w_title, WidgetLogic.carNick(ctx));
            v.setTextViewText(R.id.w_fuel, WidgetLogic.def(WidgetLogic.cached(ctx, WidgetLogic.K_FUEL)));
            v.setTextViewText(R.id.w_range, WidgetLogic.def(WidgetLogic.cached(ctx, WidgetLogic.K_RANGE)));
            v.setTextViewText(R.id.w_mileage, WidgetLogic.def(WidgetLogic.cached(ctx, WidgetLogic.K_MILEAGE)));
            v.setTextViewText(R.id.w_battery, WidgetLogic.def(WidgetLogic.cached(ctx, WidgetLogic.K_BATTERY)));
            v.setTextViewText(R.id.w_tyres, WidgetLogic.def(WidgetLogic.cached(ctx, WidgetLogic.K_TYRES)));
            v.setTextViewText(R.id.w_btn_trunk, WidgetLogic.trunkOpen(ctx) ? "关尾门" : "开尾门");

            v.setTextViewText(R.id.w_status, WidgetLogic.statusOf(ctx, widgetId));
            // 右上角控车通道切换：网络 ⇄ 蓝牙钥匙
            boolean ble = WidgetLogic.bleMode(ctx);
            v.setTextViewText(R.id.w_mode, WidgetLogic.modeChip(ctx));
            v.setTextColor(R.id.w_mode, ble ? 0xFF0A84FF : 0xFF77818F);
            v.setOnClickPendingIntent(R.id.w_mode, WidgetLogic.pi(ctx, WidgetProvider.class, widgetId, 8, WidgetLogic.ACTION_MODE, null));
            v.setOnClickPendingIntent(R.id.w_info, WidgetLogic.pi(ctx, WidgetProvider.class, widgetId, 9, WidgetLogic.ACTION_REFRESH, null));
            // 标题与整卡空白区域也绑成「刷新车况」：不给系统留兜底点击（否则部分桌面会当成「打开应用」）
            v.setOnClickPendingIntent(R.id.w_title, WidgetLogic.pi(ctx, WidgetProvider.class, widgetId, 9, WidgetLogic.ACTION_REFRESH, null));
            v.setOnClickPendingIntent(R.id.w_root, WidgetLogic.pi(ctx, WidgetProvider.class, widgetId, 9, WidgetLogic.ACTION_REFRESH, null));
            // 2 行 × 3 列严格对齐；命令索引见 WidgetLogic.CMD_FIXED（0解锁 1锁车 2启动 3尾门 4寻车 5熄火）
            int[] views = { R.id.w_btn_unlock, R.id.w_btn_lock, R.id.w_btn_engine,
                    R.id.w_btn_engineoff, R.id.w_btn_trunk, R.id.w_btn_find };
            int[] cmds = { 0, 1, 2, 5, 3, 4 };
            for (int i = 0; i < views.length; i++) {
                v.setOnClickPendingIntent(views[i],
                        WidgetLogic.pi(ctx, WidgetProvider.class, widgetId, cmds[i], WidgetLogic.ACTION_CMD, new int[]{ cmds[i] }));
            }
            mgr.updateAppWidget(widgetId, v);
        } catch (Exception e) {
            android.util.Log.e("CarWidget", "render big failed", e);
        }
    }
}
