package com.changan.carctrl;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import org.json.JSONObject;

/**
 * 电池优化白名单引导：后台 BLE 静默保活在 Doze / 厂商省电策略下会被冻结，
 * 必须把本应用加入白名单（忽略电池优化）后台连接才稳。
 *
 * 这里刻意做成「应用内自助」而不是靠命令行：
 * 普通用户装上就能通过系统弹窗一键加白，不需要连电脑、不需要 shell。
 */
public final class PowerOpt {
    private static final String TAG = "PowerOpt";
    private static final String SP = "sx_native_ui";
    private static final String K_ASKED = "power_asked";

    private PowerOpt() {
    }

    public static boolean ignored(Context ctx) {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
            PowerManager pm = (PowerManager) ctx.getApplicationContext()
                    .getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
        } catch (Throwable t) {
            SxLog.w(TAG, "ignored check failed", t);
            return false;
        }
    }

    public static JSONObject status(Context ctx) {
        JSONObject o = new JSONObject();
        try {
            boolean ig = ignored(ctx);
            o.put("ignored", ig)
                    .put("needed", Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
                    .put("asked", asked(ctx))
                    .put("ok", ig);
        } catch (Throwable t) {
            try { o.put("ok", false).put("msg", String.valueOf(t)); } catch (Throwable ignored) { SxLog.quiet("PowerOpt", ignored); }
        }
        return o;
    }

    private static boolean asked(Context ctx) {
        try {
            return ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).getBoolean(K_ASKED, false);
        } catch (Throwable t) {
            return false;
        }
    }

    private static void markAsked(Context ctx) {
        try {
            ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit().putBoolean(K_ASKED, true).apply();
        } catch (Throwable t) {
            SxLog.quiet("PowerOpt", t);
        }
    }

    /**
     * 应用内自助加白：已加白直接返回；没加白就拉起系统「允许后台运行」弹窗。
     * force=false 时只在第一次询问（冷启动自动调用用这个），force=true 由用户点击触发、每次都弹。
     */
    public static JSONObject askOnce(Context ctx, boolean force) {
        JSONObject o = new JSONObject();
        try {
            if (ignored(ctx)) {
                return o.put("ok", true).put("ignored", true).put("asked", true)
                        .put("msg", "已加入电池优化白名单");
            }
            if (!force && asked(ctx)) {
                return o.put("ok", false).put("ignored", false).put("asked", true)
                        .put("msg", "尚未加入电池优化白名单");
            }
            markAsked(ctx);
            boolean sent = requestIgnore(ctx);
            return o.put("ok", sent).put("ignored", false).put("asked", true)
                    .put("msg", sent ? "请在系统弹窗里选「允许」" : "请到系统设置里允许本应用后台运行");
        } catch (Throwable t) {
            try {
                o.put("ok", false).put("msg", "引导失败：" + t);
            } catch (Throwable ignored) { SxLog.quiet("PowerOpt", ignored); }
        }
        return o;
    }

    /** 跳转电池优化白名单设置（返回是否成功发出 Intent）。 */
    public static boolean requestIgnore(Context ctx) {
        try {
            Intent it;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                it = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                        .setData(Uri.parse("package:" + ctx.getPackageName()));
            } else {
                it = new Intent(Settings.ACTION_SETTINGS);
            }
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(it);
            return true;
        } catch (Throwable t) {
            SxLog.w(TAG, "requestIgnore failed", t);
            // 兜底：打开应用详情页，用户手动设置
            try {
                Intent it = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.parse("package:" + ctx.getPackageName()))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(it);
            } catch (Throwable ignored) { SxLog.quiet("PowerOpt", ignored); }
            return false;
        }
    }
}
