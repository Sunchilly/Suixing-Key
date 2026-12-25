package com.changan.carctrl;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 崩溃兜底：把未捕获异常的栈写到应用私有目录，下次启动可读。
 *
 * <p>只留最后一次，覆盖写，不会把存储撑大；不联网、不上传。
 * 目的是用户说“闪退了”时至少能拿到一行真实原因，而不是只能靠猜。
 */
public final class CrashGuard {
    private static final String TAG = "SxCrash";
    private static final String FILE_NAME = "crash-last.txt";
    private static volatile boolean installed = false;

    private CrashGuard() {}

    public static void install(final Context context) {
        if (installed) return;
        installed = true;
        final Context app = context.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    save(app, t, e);
                } catch (Throwable ignored) {
                    SxLog.quiet("CrashGuard", ignored);
                }
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
    }

    private static void save(Context app, Thread t, Throwable e) throws Exception {
        String ver = "?";
        try {
            android.content.pm.PackageInfo pi = app.getPackageManager()
                    .getPackageInfo(app.getPackageName(), 0);
            ver = pi.versionName + "(" + pi.versionCode + ")";
        } catch (Throwable v) {
            SxLog.quiet("CrashGuard.version", v);
        }
        StringBuilder sb = new StringBuilder();
        sb.append("time=").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()))
                .append("\nthread=").append(t == null ? "?" : t.getName())
                .append("\nversion=").append(ver).append("\n\n");
        sb.append(Log.getStackTraceString(e));
        File f = new File(app.getFilesDir(), FILE_NAME);
        Writer w = null;
        try {
            w = new OutputStreamWriter(new FileOutputStream(f, false), "UTF-8");
            w.write(sb.toString());
        } finally {
            if (w != null) w.close();
        }
        SxLog.e(TAG, "crash saved -> " + f.getAbsolutePath());
    }

    /** 取上一次崩溃记录；没有则返回空串。 */
    public static String readLast(Context context) {
        try {
            File f = new File(context.getApplicationContext().getFilesDir(), FILE_NAME);
            if (!f.exists()) return "";
            byte[] b = new byte[(int) Math.min(f.length(), 64 * 1024)];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            try {
                int n = in.read(b);
                return n <= 0 ? "" : new String(b, 0, n, "UTF-8");
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            SxLog.quiet("CrashGuard.read", t);
            return "";
        }
    }
}
