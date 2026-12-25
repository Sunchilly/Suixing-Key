package com.changan.carctrl;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.RemoteViews;
import android.widget.Toast;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 桌面小组件共享逻辑：所有样式（大卡/迷你/横条）共用的指令下发、车况刷新与缓存。
 * 点击按钮通过 PendingIntent 广播到本类，goAsync + 线程内直接调用 ApiBridge.dispatch("exec")
 * 下发指令，不启动 Activity —— 点一下即执行。兼容小米/OPPO/VIVO 等国产桌面。
 */
public final class WidgetLogic {
    private static final String TAG = "CarWidget";
    static final String PREFS = "carctrl_widget";
    public static final String ACTION_CMD = "com.changan.carctrl.action.WIDGET_CMD";
    public static final String ACTION_REFRESH = "com.changan.carctrl.action.WIDGET_REFRESH";
    public static final String ACTION_MODE = "com.changan.carctrl.action.WIDGET_MODE";
    public static final String ACTION_AC_CMD = "com.changan.carctrl.action.WIDGET_AC_CMD";

    // 车况缓存 key
    static final String K_FUEL = "w_fuel", K_RANGE = "w_range", K_MILEAGE = "w_mileage",
        K_BATTERY = "w_battery", K_TYRES = "w_tyres", K_UPDATED = "w_updated",
        K_AC_ON = "w_ac_on", K_IN_TEMP = "w_in_temp", K_OUT_TEMP = "w_out_temp", K_AC_SET = "w_ac_set";

    // 命令表：索引 -> 固定 cmd；尾门为切换（idx=3），迷你条启动/熄火用 idx=2/5
    static final String[] CMD_FIXED = { "UnLockDoor", "LockDoor", "OpenEngine", null, "RemoteSearchCar", "CloseEngine" };
    static final String[] BTN_LABELS = { "解锁", "锁车", "启动", "尾门", "鸣笛寻车", "熄火" };

    private WidgetLogic() {}

    /**
     * 共享守护线程池。旧实现每点一次按钮就 new Thread + newSingleThreadScheduledExecutor，
     * 且从不 shutdown，连续点击会积累线程、拖慢主线程，是「程序未响应」的帮凶。
     * 这里改为进程级共享池，空闲线程自动回收，看门狗只有一条线程。
     */
    private static final java.util.concurrent.ExecutorService TASK_POOL =
            java.util.concurrent.Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "car-widget-task");
                t.setDaemon(true);
                return t;
            });
    private static final java.util.concurrent.ScheduledExecutorService WATCHDOG_POOL =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "car-widget-watchdog");
                t.setDaemon(true);
                return t;
            });

    /** 广播只持有主线程极短时间：立即 finish，真正的活交给后台池，杜绝系统 10s 广播 ANR。 */
    private static Runnable finishOnce(BroadcastReceiver.PendingResult pr) {
        final java.util.concurrent.atomic.AtomicBoolean done = new java.util.concurrent.atomic.AtomicBoolean(false);
        return () -> {
            if (pr != null && done.compareAndSet(false, true)) {
                try { pr.finish(); } catch (Exception ignored) { SxLog.quiet("WidgetLogic", ignored); }
            }
        };
    }

    /** 控车广播的校验令牌：只随 PendingIntent 携带，外部 App 读不到，伪造广播会被丢弃。 */
    public static final String EXTRA_TOKEN = "w_tok";

    static String token(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String t = sp.getString("w_token", "");
        if (t == null || t.length() < 16) {
            t = java.util.UUID.randomUUID().toString().replace("-", "");
            sp.edit().putString("w_token", t).apply();
        }
        return t;
    }

    static boolean tokenOk(Context ctx, Intent it) {
        String got = it == null ? null : it.getStringExtra(EXTRA_TOKEN);
        return got != null && got.equals(token(ctx));
    }

    static PendingIntent pi(Context ctx, Class<?> cls, int widgetId, int idx, String action, int[] btnExtra) {
        Intent it = new Intent(ctx, cls);
        it.setAction(action);
        it.setData(Uri.parse("carctrl://widget/" + cls.getSimpleName() + "/" + widgetId + "/" + idx));
        it.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        it.putExtra(EXTRA_TOKEN, token(ctx));
        if (btnExtra != null) it.putExtra("btn", btnExtra[0]);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (android.os.Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, widgetId * 100 + idx + cls.getName().hashCode() % 1000, it, flags);
    }

    /** 处理命令广播：后台下发 + 9 秒看门狗，任何情况下都刷新卡片，绝不出现永久“正在下发”。 */
    static void handleCmd(Context ctx, Intent intent, BroadcastReceiver.PendingResult pr, Class<?> cls) {
        // 安全闸：小组件 Receiver 是 exported 的，必须确认广播来自我们自己的 PendingIntent
        if (!tokenOk(ctx, intent)) {
            Log.w(TAG, "丢弃无令牌的控车广播（可能来自第三方 App）");
            if (pr != null) pr.finish();
            return;
        }
        final AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        final int widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        final int idx = intent.getIntExtra("btn", -1);
        if (idx < 0 || idx >= CMD_FIXED.length || widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            if (pr != null) pr.finish();
            return;
        }
        final SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        final boolean trunkToggle = idx == 3;
        final String cmd = trunkToggle ? (sp.getBoolean("trunk_open", false) ? "CloseTrunk" : "OpenTrunk") : CMD_FIXED[idx];
        final String label = trunkToggle ? ("CloseTrunk".equals(cmd) ? "关尾门" : "开尾门") : BTN_LABELS[idx];
        // 与快捷控车共用控车方式：蓝牙钥匙模式下，支持的指令直接走手机 BLE 下发（近场离线可用）；
        // 启动/熄火等蓝牙钥匙不支持的指令仍走云端通道。
        final boolean bleMode = bleMode(ctx);
        final boolean bleCapable = "UnLockDoor".equals(cmd) || "LockDoor".equals(cmd)
                || "OpenWindow".equals(cmd) || "CloseWindow".equals(cmd)
                || "RemoteSearchCar".equals(cmd) || "OpenTrunk".equals(cmd) || "CloseTrunk".equals(cmd);
        final boolean useBle = bleMode && bleCapable;
        setStatus(ctx, widgetId, label + (useBle ? " · 蓝牙下发中…" : " · 正在下发…"));
        refreshAll(ctx, cls, null); // 立刻把“正在下发”画到卡片上

        final java.util.concurrent.atomic.AtomicBoolean completed = new java.util.concurrent.atomic.AtomicBoolean(false);
        final Runnable finishPr = finishOnce(pr);
        // 看门狗只负责改写卡片文案，绝不持有广播 PendingResult。
        // 云端 30 秒；蓝牙整链（扫描+建链+认证+可能补下载钥匙+控车）最长约 90 秒，给 100 秒。
        final long watchdogSec = useBle ? 100 : 30;
        WATCHDOG_POOL.schedule(() -> {
            if (completed.get()) return;
            String time = new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date());
            setStatus(ctx, widgetId, "✕ " + label + " · 下发超时 " + time);
            refreshAll(ctx, cls, null);
        }, watchdogSec, java.util.concurrent.TimeUnit.SECONDS);

        TASK_POOL.execute(() -> {
            String msg; boolean ok = false;
            try {
                if (useBle) {
                    JSONObject r = BleBridge.exec(ctx, cmd);
                    ok = r.optBoolean("ok", false) && !r.optBoolean("timeout", false);
                    if (ok) {
                        msg = "已确认";
                    } else if (r.optBoolean("timeout", false)) {
                        msg = "超时已阻断";
                    } else {
                        msg = r.optString("msg", "蓝牙下发失败");
                    }
                } else {
                    String raw = new ApiBridge(ctx, 8000).dispatch("control", new JSONObject().put("cmd", cmd));
                    JSONObject r = new JSONObject(raw == null ? "{}" : raw);
                    if (r.has("error")) {
                        msg = authHint(r.optString("error", "下发失败"));
                    } else if (r.optBoolean("ok", false)) {
                        ok = !r.optBoolean("timeout", false);
                        msg = ok ? r.optString("msg", "执行成功") : r.optString("msg", "车辆未响应");
                    } else {
                        msg = authHint(r.optString("msg", "下发失败"));
                    }
                }
            } catch (Exception e) {
                msg = e.getMessage() == null ? "网络异常" : e.getMessage();
                Log.w(TAG, "widget cmd failed: " + cmd, e);
            }
            try {
                if (ok && trunkToggle) sp.edit().putBoolean("trunk_open", "OpenTrunk".equals(cmd)).apply();
                if (ok && "LockDoor".equals(cmd)) sp.edit().putBoolean("mini_locked", true).apply();
                if (ok && "UnLockDoor".equals(cmd)) sp.edit().putBoolean("mini_locked", false).apply();
                if (ok && "OpenEngine".equals(cmd)) sp.edit().putBoolean("mini_engine_on", true).apply();
                if (ok && "CloseEngine".equals(cmd)) sp.edit().putBoolean("mini_engine_on", false).apply();
                String time = new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date());
                String shortMsg = msg == null ? "" : msg;
                if (shortMsg.length() > 12) shortMsg = shortMsg.substring(0, 12) + "…";
                setStatus(ctx, widgetId, (ok ? "✓ " : "✕ ") + label + " · " + shortMsg + " " + time);
                refreshAll(ctx, cls, null); // 结果必须立刻重绘，否则卡片停在旧状态
                final String toast = ok ? ("「" + label + "」已下发") : ("「" + label + "」失败：" + shortMsg);
                new Handler(Looper.getMainLooper()).post(() -> {
                    try { Toast.makeText(ctx, toast, Toast.LENGTH_SHORT).show(); } catch (Exception ignore) { SxLog.quiet("WidgetLogic", ignore); }
                });
            } finally {
                completed.set(true);
                finishPr.run();
            }
        });
        // 核心修复：广播在主线程立刻结束，不等待任何网络/蓝牙结果 —— 彻底消除「程序未响应」
        finishPr.run();
    }

    /** 当前控车通道：true = 蓝牙钥匙，false = 网络（云端）。与网页端/App 共用 carctrl/ctrl_mode。 */
    static boolean bleMode(Context ctx) {
        try {
            return "ble".equals(ctx.getSharedPreferences("carctrl", Context.MODE_PRIVATE)
                    .getString("ctrl_mode", "cloud"));
        } catch (Exception e) {
            return false;
        }
    }

    /** 小组件右上角标签文案。 */
    static String modeChip(Context ctx) {
        return bleMode(ctx) ? "蓝牙 ⇄" : "云端 ⇄";
    }

    /** 小组件右上角点击：在「网络」与「蓝牙钥匙」之间切换，并刷新全部样式的小组件。 */
    static void toggleMode(Context ctx, Intent intent, BroadcastReceiver.PendingResult pr, Class<?> cls) {
        if (!tokenOk(ctx, intent)) {
            Log.w(TAG, "丢弃无令牌的模式切换广播（可能来自第三方 App）");
            if (pr != null) pr.finish();
            return;
        }
        try {
            final boolean next = !bleMode(ctx);
            ctx.getSharedPreferences("carctrl", Context.MODE_PRIVATE).edit()
                    .putString("ctrl_mode", next ? "ble" : "cloud").apply();
            final String toast = next
                    ? "已切换为蓝牙钥匙（解锁/锁车/寻车/尾门走手机蓝牙）"
                    : "已切换为网络通道（云端下发）";
            // 三种样式共用同一份偏好，全部刷新，避免大小卡片显示不一致
            Class<?>[] providers = { WidgetProvider.class, WidgetMiniProvider.class,
                    WidgetBarProvider.class, WidgetAcProvider.class };
            for (Class<?> p : providers) refreshAll(ctx, p, null);
            new Handler(Looper.getMainLooper()).post(() -> {
                try { Toast.makeText(ctx, toast, Toast.LENGTH_SHORT).show(); } catch (Exception ignore) { SxLog.quiet("WidgetLogic", ignore); }
            });
        } catch (Exception e) {
            Log.w(TAG, "toggleMode", e);
        } finally {
            if (pr != null) {
                try { pr.finish(); } catch (Exception ignored) { SxLog.quiet("WidgetLogic", ignored); }
            }
        }
    }

    private static String authHint(String msg) {
        String m = msg == null ? "下发失败" : msg;
        if (m.contains("登录") || m.contains("token") || m.contains("Token") || m.contains("401")) {
            return "登录过期，请打开App";
        }
        return m;
    }

    /**
     * 空调小组件：btn idx 0=降温 1=升温 2=开关切换。
     * 使用官方 OpenAir 参数（temperature / airTempSupplement / airModel / windPower）。
     */
    static void handleAcCmd(Context ctx, Intent intent, BroadcastReceiver.PendingResult pr, Class<?> cls) {
        if (!tokenOk(ctx, intent)) {
            Log.w(TAG, "丢弃无令牌的空调广播（可能来自第三方 App）");
            if (pr != null) pr.finish();
            return;
        }
        final int widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        final int idx = intent.getIntExtra("btn", -1);
        if (idx < 0 || idx > 2 || widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            if (pr != null) pr.finish();
            return;
        }
        final SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int temp = sp.getInt("ac_temp", 24);
        int mode = sp.getInt("ac_mode", 0);
        int wind = sp.getInt("ac_wind", 3);
        boolean on = sp.getBoolean(K_AC_ON, false);   // 与 saveCarStatus 写入的 w_ac_on 保持同一 key
        final String cmd;
        final JSONObject params = new JSONObject();
        final String label;
        try {
            if (idx == 0 || idx == 1) {
                temp = Math.max(18, Math.min(32, temp + (idx == 1 ? 1 : -1)));
                sp.edit().putInt("ac_temp", temp).apply();
                label = (idx == 1 ? "升温到 " : "降温到 ") + temp + "°C";
                if (!on) {
                    setStatus(ctx, widgetId, "设定温度 " + temp + "°C（空调关闭中）");
                    refreshAll(ctx, cls, null);
                    if (pr != null) pr.finish();
                    return;
                }
                cmd = "OpenAir";
                params.put("temperature", temp).put("airTempSupplement", "0")
                        .put("airModel", mode).put("windPower", wind);
            } else {
                if (on) {
                    cmd = "CloseAir";
                    label = "关闭空调";
                    params.put("airStatus", 0);
                } else {
                    cmd = "OpenAir";
                    label = "开启空调 " + temp + "°C";
                    params.put("temperature", temp).put("airTempSupplement", "0")
                            .put("airModel", mode).put("windPower", wind);
                }
            }
        } catch (Exception e) {
            if (pr != null) pr.finish();
            return;
        }
        setStatus(ctx, widgetId, label + " · 正在下发…");
        refreshAll(ctx, cls, null);

        final java.util.concurrent.atomic.AtomicBoolean completed = new java.util.concurrent.atomic.AtomicBoolean(false);
        final Runnable finishPr = finishOnce(pr);
        TASK_POOL.execute(() -> {
            boolean ok = false; String msg;
            try {
                JSONObject req = new JSONObject().put("cmd", cmd).put("params", params);
                String raw = new ApiBridge(ctx, 8000).dispatch("exec", req);
                JSONObject r = new JSONObject(raw == null ? "{}" : raw);
                if (r.has("error")) msg = authHint(r.optString("error", "下发失败"));
                else if (r.optBoolean("ok", false)) {
                    ok = !r.optBoolean("timeout", false);
                    msg = ok ? r.optString("msg", "执行成功") : r.optString("msg", "车辆未响应");
                } else msg = authHint(r.optString("msg", "下发失败"));
            } catch (Exception e) {
                msg = e.getMessage() == null ? "网络异常" : e.getMessage();
            }
            try {
                if (ok && "OpenAir".equals(cmd)) sp.edit().putBoolean(K_AC_ON, true).apply();
                if (ok && "CloseAir".equals(cmd)) sp.edit().putBoolean(K_AC_ON, false).apply();
                String time = new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date());
                String shortMsg = msg == null ? "" : msg;
                if (shortMsg.length() > 12) shortMsg = shortMsg.substring(0, 12) + "…";
                setStatus(ctx, widgetId, (ok ? "✓ " : "✕ ") + label + " · " + shortMsg + " " + time);
                refreshAll(ctx, cls, null);
                if (ok) refreshStatusQuiet(ctx);
            } finally {
                completed.set(true);
                finishPr.run();
            }
        });
        WATCHDOG_POOL.schedule(() -> {
            if (completed.get()) return;
            String time = new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date());
            setStatus(ctx, widgetId, "✕ " + label + " · 下发超时 " + time);
            refreshAll(ctx, cls, null);
        }, 30, java.util.concurrent.TimeUnit.SECONDS);
        finishPr.run();
    }

    private static void refreshStatusQuiet(Context ctx) {
        try {
            TASK_POOL.execute(() -> {
                try {
                    String raw = new ApiBridge(ctx, 8000).dispatch("status", new JSONObject());
                    JSONObject out = new JSONObject(raw == null ? "{}" : raw);
                    JSONObject car = out.optJSONObject("carStatus");
                    if (car != null && car.length() > 0) {
                        saveCarStatus(ctx, car);
                        refreshAll(ctx, WidgetAcProvider.class, null);
                    }
                } catch (Exception ignored) { SxLog.quiet("WidgetLogic", ignored); }
            });
        } catch (Exception ignored) { SxLog.quiet("WidgetLogic", ignored); }
    }

    /** 刷新车况：dispatch status -> 写缓存 -> 刷新全部该样式实例 */
    static void refreshStatus(Context ctx, Class<?> cls, BroadcastReceiver.PendingResult pr) {
        final Runnable finishPr = finishOnce(pr);
        TASK_POOL.execute(() -> {
            boolean ok = false; String err = null;
            try {
                String raw = new ApiBridge(ctx, 8000).dispatch("status", new JSONObject());
                JSONObject out = new JSONObject(raw == null ? "{}" : raw);
                if (out.has("error")) err = out.optString("error", "获取车况失败");
                else {
                    JSONObject car = out.optJSONObject("carStatus");
                    if (car == null || car.length() == 0) err = "车况数据为空";
                    else { saveCarStatus(ctx, car); ok = true; }
                }
            } catch (Exception e) {
                err = e.getMessage() == null ? "网络异常" : e.getMessage();
                Log.w(TAG, "widget refresh status failed", e);
            }
            try {
                String time = new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date());
                String refreshLabel = ok ? ("车况已更新 " + time) : ("车况刷新失败 " + time);
                try {
                    int[] widgetIds = AppWidgetManager.getInstance(ctx)
                            .getAppWidgetIds(new ComponentName(ctx, cls));
                    if (widgetIds != null) for (int widgetId : widgetIds) setStatus(ctx, widgetId, refreshLabel);
                } catch (Exception ignored) { SxLog.quiet("WidgetLogic", ignored); }
                if (!ok) {
                    final String f = err == null ? "车况刷新失败" : ("车况刷新失败：" + err);
                    new Handler(Looper.getMainLooper()).post(() -> {
                        try { Toast.makeText(ctx, f, Toast.LENGTH_SHORT).show(); } catch (Exception ignore) { SxLog.quiet("WidgetLogic", ignore); }
                    });
                }
                refreshAll(ctx, cls, null);
            } catch (Throwable ignored) { SxLog.quiet("WidgetLogic", ignored); }
        });
        // 立即结束广播，车况拉取在后台进行
        finishPr.run();
    }

    static void setStatus(Context ctx, int widgetId, String status) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("status_" + widgetId, status).apply();
    }

    static String statusOf(Context ctx, int widgetId) {
        String s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("status_" + widgetId, null);
        if (s == null || s.isEmpty()) {
            // 首次上桌：若车况缓存为空，给引导文案而非空白；有缓存则提示可直接使用
            boolean hasCache = cached(ctx, K_UPDATED) != null;
            return hasCache ? "轻触按钮直接控车" : "轻触标题刷新车况";
        }
        return s;
    }

    static synchronized void saveCarStatus(Context ctx, JSONObject car) {
        if (car == null || ctx == null) return;
        SharedPreferences.Editor ed = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        try {
            double liters = num(car, "fuelLeftover", "fuelLiter");
            if (liters > 0 && liters < 200) ed.putString(K_FUEL, String.format(Locale.CHINA, "%.1f", liters) + " L");
            double range = num(car, "remainedOilMile", "range", "remainingRange");
            if (range > 0) ed.putString(K_RANGE, String.format(Locale.CHINA, "%.0f", range) + " km");
            double odo = num(car, "totalOdometer", "mileage", "totalMileage");
            if (odo > 0) ed.putString(K_MILEAGE, String.format(Locale.CHINA, "%.1f", odo) + " km");
            double batt = num(car, "batteryVoltage", "battery");
            if (batt > 0) ed.putString(K_BATTERY, String.format(Locale.CHINA, "%.1f", batt) + " V");
            double lf = num(car, "lfTyrePressure"), rf = num(car, "rfTyrePressure");
            double lr = num(car, "lrTyrePressure"), rr = num(car, "rrTyrePressure");
            if (lf > 0 && rf > 0 && lr > 0 && rr > 0)
                ed.putString(K_TYRES, (int) lf + "·" + (int) rf + "·" + (int) lr + "·" + (int) rr);
            // 空调相关：开关状态、车内温度、车外温度、设定温度
            double air = num(car, "airStatus");
            if (air >= 0) ed.putBoolean(K_AC_ON, Math.abs(air - 1) < 0.01);
            String inT = firstStr(car, "inAirTemperature", "vehicleTemperature", "insideTemperature", "inTemp");
            String outT = firstStr(car, "environmentalTemp", "outsideTemperature", "outTemp");
            String setT = firstStr(car, "airConditioningSetTemperature");
            ed.putString(K_IN_TEMP, inT);
            ed.putString(K_OUT_TEMP, outT);
            ed.putString(K_AC_SET, setT);
            if (setT != null && !setT.isEmpty()) {
                try { ed.putInt("ac_temp", (int) Math.round(Double.parseDouble(setT))); } catch (Exception ignore) { SxLog.quiet("WidgetLogic", ignore); }
            }
            // 迷你小组件「启动/熄火」与锁车状态随实时车况同步，而不是只在本地点按时更新
            // 发动机判定统一走 CarState（fireStatus 为主；云端 engineStatus/engineSpeed 熄火后可能残留旧值）
            int engState = CarState.engineState(car);
            if (engState != CarState.ENGINE_UNKNOWN) {
                ed.putBoolean("mini_engine_on", engState == CarState.ENGINE_ON);
            }
            String lockStr = firstStr(car, "lockedStatus", "lockStatus", "doorLockStatus", "centralLockStatus");
            if (!lockStr.isEmpty()) {
                String ls = lockStr.toLowerCase(Locale.ROOT);
                if ("closed".equals(ls) || "locked".equals(ls) || "lock".equals(ls)
                        || "1".equals(ls) || "true".equals(ls) || "on".equals(ls) || "yes".equals(ls)) {
                    ed.putBoolean("mini_locked", true);
                } else if ("open".equals(ls) || "opened".equals(ls) || "unlocked".equals(ls)
                        || "0".equals(ls) || "false".equals(ls) || "off".equals(ls) || "no".equals(ls)) {
                    ed.putBoolean("mini_locked", false);
                }
            }
            ed.putString(K_UPDATED, new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date()));
        } catch (Exception e) { Log.w(TAG, "saveCarStatus", e); }
        ed.apply();
    }

    static String firstStr(JSONObject o, String... keys) {
        for (String k : keys) {
            try {
                Object v = o.opt(k);
                if (v == null || v == JSONObject.NULL) continue;
                String s = String.valueOf(v).trim();
                if (!s.isEmpty() && !"null".equalsIgnoreCase(s)) return s;
            } catch (Exception ignore) { SxLog.quiet("WidgetLogic", ignore); }
        }
        return "";
    }

    /** App 前台拉到车况后调用：写缓存 + 刷新所有样式 */
    public static void syncFromApp(Context ctx, JSONObject car) {
        if (ctx == null || car == null) return;
        saveCarStatus(ctx, car);
        Class<?>[] providers = { WidgetProvider.class, WidgetMiniProvider.class, WidgetBarProvider.class, WidgetAcProvider.class };
        for (Class<?> p : providers) refreshAll(ctx, p, null);
    }

    static void refreshAll(Context ctx, Class<?> cls, RemoteViews ignored) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
            int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, cls));
            if (ids != null) for (int id : ids) {
                if (cls == WidgetProvider.class) WidgetProvider.render(ctx, mgr, id);
                else if (cls == WidgetMiniProvider.class) WidgetMiniProvider.render(ctx, mgr, id);
                else if (cls == WidgetBarProvider.class) WidgetBarProvider.render(ctx, mgr, id);
                else if (cls == WidgetAcProvider.class) WidgetAcProvider.render(ctx, mgr, id);
            }
        } catch (Exception e) { Log.w(TAG, "refreshAll", e); }
    }

    /** 四种样式的类表：凡是「刷新所有卡片」的动作都照这个顺序走。 */
    static final Class<?>[] ALL_PROVIDERS = { WidgetProvider.class, WidgetMiniProvider.class,
            WidgetBarProvider.class, WidgetAcProvider.class };

    /** 心跳周期：Doze 下系统允许每 9~15 分钟唤醒一次，取 15 分钟既不耗电也不至于让卡片停住。 */
    static final long TICK_MS = 15 * 60 * 1000L;

    /** 开机/应用更新后由广播调用：桌面上还有卡片就补排心跳并重画一次。 */
    public static void keepAlive(Context ctx) {
        if (ctx == null) return;
        try {
            if (hasAnyWidget(ctx)) {
                scheduleTick(ctx);
                renderAll(ctx);
            }
        } catch (Throwable ignored) { SxLog.quiet("WidgetLogic", ignored); }
    }

    /** 桌面上是否还挂着任意一种样式；全撤掉就停闹钟，不留后台唤醒。 */
    static boolean hasAnyWidget(Context ctx) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
            for (Class<?> p : ALL_PROVIDERS) {
                int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, p));
                if (ids != null && ids.length > 0) return true;
            }
        } catch (Exception ignored) { SxLog.quiet("WidgetLogic", ignored); }
        return false;
    }

    private static PendingIntent tickPi(Context ctx) {
        Intent it = new Intent(ctx, WidgetTick.class);
        it.setAction(WidgetTick.ACTION_TICK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (android.os.Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, 0x7E1, it, flags);
    }

    /**
     * 排下一跳心跳。用 setAndAllowWhileIdle 而不是 updatePeriodMillis：
     * 前者在 Doze 里也会被放行，后者会被系统一路推迟到「卡片看起来死掉」。
     */
    static void scheduleTick(Context ctx) {
        try {
            android.app.AlarmManager am = (android.app.AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            am.setAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME,
                    android.os.SystemClock.elapsedRealtime() + TICK_MS, tickPi(ctx));
        } catch (Throwable e) {
            Log.w(TAG, "scheduleTick", e);
        }
    }

    static void cancelTick(Context ctx) {
        try {
            android.app.AlarmManager am = (android.app.AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(tickPi(ctx));
        } catch (Throwable ignored) { SxLog.quiet("WidgetLogic", ignored); }
    }

    /** 只读缓存重画四种样式，不联网：冷启动、心跳占位、切换通道时用，避免卡片先白一下。 */
    static void renderAll(Context ctx) {
        for (Class<?> p : ALL_PROVIDERS) refreshAll(ctx, p, null);
    }

    /** 把一条状态文案写到该样式所有实例上。 */
    static void setStatusAll(Context ctx, String label) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
            for (Class<?> p : ALL_PROVIDERS) {
                int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, p));
                if (ids == null) continue;
                for (int id : ids) setStatus(ctx, id, label);
            }
        } catch (Exception ignored) { SxLog.quiet("WidgetLogic", ignored); }
    }

    /**
     * 一次网络请求刷新全部样式。
     * 原来每种样式各自在 onUpdate 里拉一次车况，桌面上放了三种卡就会同时发三次请求，
     * 既慢又容易被云端限流；这里合并成一次，成功后统一重绘。
     */
    static void refreshAllProvidersStatus(Context ctx, BroadcastReceiver.PendingResult pr) {
        renderAll(ctx);
        final Runnable finishPr = finishOnce(pr);
        TASK_POOL.execute(() -> {
            boolean ok = false;
            String err = null;
            try {
                String raw = new ApiBridge(ctx, 8000).dispatch("status", new JSONObject());
                JSONObject out = new JSONObject(raw == null ? "{}" : raw);
                if (out.has("error")) err = out.optString("error", "获取车况失败");
                else {
                    JSONObject car = out.optJSONObject("carStatus");
                    if (car == null || car.length() == 0) err = "车况数据为空";
                    else {
                        saveCarStatus(ctx, car);
                        ok = true;
                    }
                }
            } catch (Exception e) {
                err = e.getMessage() == null ? "网络异常" : e.getMessage();
                Log.w(TAG, "widget tick refresh failed", e);
            }
            try {
                String time = new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date());
                setStatusAll(ctx, ok ? ("车况已更新 " + time) : ("车况刷新失败 " + time));
                renderAll(ctx);
                if (!ok && err != null) Log.w(TAG, "小组件刷新失败：" + err);
            } finally {
                finishPr.run();
            }
        });
        finishPr.run();
    }

    static double num(JSONObject o, String... keys) {
        for (String k : keys) {
            try {
                Object v = o.opt(k);
                if (v instanceof Number) return ((Number) v).doubleValue();
                if (v instanceof String && !((String) v).isEmpty()) return Double.parseDouble((String) v);
            } catch (Exception ignore) { SxLog.quiet("WidgetLogic", ignore); }
        }
        return -1;
    }

    static String def(String s) { return s == null || s.isEmpty() ? "--" : s; }
    /** 桌面卡片标题统一显示用户自己取的昵称；未登录/未取昵称时用中性名，不暴露车型 */
    static String carNick(Context ctx) {
        String n = ctx.getSharedPreferences("carctrl", Context.MODE_PRIVATE).getString("carName", "");
        if (n != null) n = n.trim();
        return (n == null || n.isEmpty()) ? "我的爱车" : n;
    }
    static String cached(Context ctx, String key) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null);
    }
    static boolean trunkOpen(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("trunk_open", false);
    }
    static BroadcastReceiver.PendingResult goAsyncSafely(BroadcastReceiver r) {
        try { return r.goAsync(); } catch (Exception e) { return null; }
    }
}
