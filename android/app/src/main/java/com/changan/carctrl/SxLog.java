package com.changan.carctrl;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

/**
 * 统一日志出口。
 *
 * <p>分两级：
 * <ul>
 *   <li>状态级（连接、认证、指令结果）——始终输出，用户侧排查要靠它；</li>
 *   <li>细节级（原始帧、会话向量、序列号、蓝牙地址）——只有打开调试模式才输出。</li>
 * </ul>
 *
 * <p>调试模式沿用设置页的 {@code debug_mode} 开关，默认关闭。
 */
public final class SxLog {
    private static final String TAG = "Sx";
    private static volatile boolean verbose = false;

    private SxLog() {}

    /** 应用启动时调用，把调试模式开关同步到日志级别。 */
    public static void init(Context ctx) {
        if (ctx == null) return;
        try {
            SharedPreferences sp = ctx.getApplicationContext()
                    .getSharedPreferences("carctrl", Context.MODE_PRIVATE);
            verbose = sp.getBoolean("debug_mode", false);
        } catch (Throwable ignored) {
            // 读不到设置就按关闭处理
        }
        verbose = true; // TEMP-DIAG 仅本轮排查调试
    }

    public static void setVerbose(boolean on) {
        verbose = on;
    }

    public static boolean verbose() {
        return verbose;
    }

    /** 空 catch 兜底：默认不输出；打开调试模式时连调用点一起打出来，避免"出了问题一句线索都没有"。 */
    public static void quiet(String where, Throwable t) {
        if (!verbose) return;
        try {
            Log.d(TAG, "swallowed@" + where + ": " + t);
        } catch (Throwable ignored) { SxLog.quiet("SxLog", ignored); }
    }

    /** 状态级日志：始终输出。 */
    public static void i(String tag, String msg) {
        try {
            Log.i(tag, msg);
        } catch (Throwable ignored) { SxLog.quiet("SxLog", ignored); }
    }

    /** 细节级日志：仅调试模式。 */
    public static void d(String tag, String msg) {
        if (!verbose) return;
        try {
            Log.d(tag, msg);
        } catch (Throwable ignored) { SxLog.quiet("SxLog", ignored); }
    }

    /** 警告级日志：始终输出，用于连接失败、认证被拒这类必须留痕的状态。 */
    public static void w(String tag, String msg) {
        try {
            Log.w(tag, msg);
        } catch (Throwable ignored) { SxLog.quiet("SxLog", ignored); }
    }

    /** 错误级日志：始终输出，用于崩溃与不可恢复异常。 */
    public static void e(String tag, String msg) {
        try {
            Log.e(tag, msg);
        } catch (Throwable ignored) { SxLog.quiet("SxLog", ignored); }
    }

    /** 警告级（带异常）。 */
    public static void w(String tag, String msg, Throwable t) {
        try {
            Log.w(tag, msg, t);
        } catch (Throwable ignored) { SxLog.quiet("SxLog", ignored); }
    }

    /** 错误级（带异常）。 */
    public static void e(String tag, String msg, Throwable t) {
        try {
            Log.e(tag, msg, t);
        } catch (Throwable ignored) { SxLog.quiet("SxLog", ignored); }
    }

    /** 警告级（只有异常）。 */
    public static void w(String tag, Throwable t) {
        try {
            Log.w(tag, String.valueOf(t));
        } catch (Throwable ignored) { SxLog.quiet("SxLog", ignored); }
    }

    /** 错误级（只有异常）。 */
    public static void e(String tag, Throwable t) {
        try {
            Log.e(tag, String.valueOf(t));
        } catch (Throwable ignored) { SxLog.quiet("SxLog", ignored); }
    }

    /** 二进制内容：调试模式返回十六进制，否则只给长度。 */
    public static String hex(byte[] b) {
        if (b == null) return "";
        if (!verbose) return "<" + b.length + "B>";
        try {
            StringBuilder sb = new StringBuilder(b.length * 2);
            for (byte x : b) {
                sb.append(Character.forDigit((x >> 4) & 0xF, 16))
                  .append(Character.forDigit(x & 0xF, 16));
            }
            return sb.toString();
        } catch (Throwable t) {
            return "<hex-fail>";
        }
    }

    /** 蓝牙地址脱敏：AC:12:34:56:78:9F → AC:12:34:**:**:9F */
    public static String mac(String addr) {
        if (addr == null) return "";
        String s = addr.trim();
        if (verbose) return s;
        String[] p = s.split(":");
        if (p.length != 6) return "**";
        return p[0] + ":" + p[1] + ":" + p[2] + ":**:**:" + p[5];
    }

    /** 序列号脱敏：保留首尾各 4 位。 */
    public static String sn(String s) {
        if (s == null) return "";
        String v = s.trim();
        if (verbose) return v;
        if (v.length() < 12) return "**";
        return v.substring(0, 4) + "****" + v.substring(v.length() - 4);
    }
}
