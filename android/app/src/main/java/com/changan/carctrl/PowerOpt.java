package com.changan.carctrl;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONObject;

/**
 * 电池优化白名单引导：后台 BLE 静默保活在 Doze / 厂商省电策略下会被冻结，
 * 必须将 App 加入电池优化白名单（忽略电池优化）才能稳定后台连接。
 * 提供状态查询与跳转设置页；不擅自跳转，由用户点击触发。
 */
public final class PowerOpt {
    private static final String TAG = "PowerOpt";

    private PowerOpt() {
    }

    public static boolean ignored(Context ctx) {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
            PowerManager pm = (PowerManager) ctx.getApplicationContext()
                    .getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
        } catch (Throwable t) {
            Log.w(TAG, "ignored check failed", t);
            return false;
        }
    }

    public static JSONObject status(Context ctx) {
        JSONObject o = new JSONObject();
        try {
            o.put("ignored", ignored(ctx))
                    .put("needed", Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
                    .put("ok", ignored(ctx));
        } catch (Throwable t) {
            try { o.put("ok", false).put("msg", String.valueOf(t)); } catch (Throwable ignored) { SxLog.quiet("PowerOpt", ignored); }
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
            Log.w(TAG, "requestIgnore failed", t);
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
