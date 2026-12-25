package com.changan.carctrl.key;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 钥匙材料诊断导出。
 *
 * 只导出「非机密」字段（证书、序号、krIndex、cywallid、personId、有效期），
 * 刻意不导出 privateKey / wrapKey / kcom —— 那三项是真正能被用来冒充钥匙的秘密，
 * 落到 /sdcard 上就等于把钥匙明文拷到外部存储。
 *
 * 输出两路：
 *  - logcat（tag=CarCtrlKeyDump，分块 3000 字符），adb 可直接读；
 *  - /sdcard/Download/suixing-keydump.txt（API 29+ 走 MediaStore，不需要任何存储权限）。
 */
public final class KeyDump {
    private static final String TAG = "CarCtrlKeyDump";
    private static final String FILE_NAME = "suixing-keydump.txt";
    private static final int CHUNK = 3000;

    private KeyDump() {}

    /** 采集一份文本快照（无钥匙时也返回说明，便于区分“没读出来”和“没有钥匙”）。 */
    public static String snapshot(Context ctx) {
        StringBuilder sb = new StringBuilder();
        DigitalKeyMaterial m = null;
        try {
            m = new DigitalKeyRepository(ctx).get();
        } catch (Throwable t) {
            sb.append("read-error=").append(t).append('\n');
        }
        if (m == null) {
            sb.append("hasKey=false\n");
            DigitalKeyRepository repo = new DigitalKeyRepository(ctx);
            sb.append("expired=").append(repo.isExpired())
              .append(" notBefore=").append(repo.notBefore())
              .append(" notAfter=").append(repo.notAfter()).append('\n');
            return sb.toString();
        }
        sb.append("hasKey=true\n");
        sb.append("krIndex=").append(m.krIndex).append('\n');
        sb.append("sn=").append(m.serialNumber).append('\n');
        sb.append("cywallid=").append(m.cyWallId).append('\n');
        sb.append("personId=").append(m.personId).append('\n');
        sb.append("disc=").append(m.discoveryValue).append('\n');
        sb.append("kcomLen=").append(m.kcom == null ? -1 : m.kcom.length()).append('\n');
        sb.append("certLen=").append(m.certificate == null ? -1 : m.certificate.length()).append('\n');
        sb.append("cert=").append(m.certificate == null ? "" : m.certificate).append('\n');
        return sb.toString();
    }

    /** 把快照写进 logcat（分块），返回写入的块数。 */
    public static int toLogcat(String text) {
        int n = 0;
        for (int i = 0; i < text.length(); i += CHUNK) {
            String part = text.substring(i, Math.min(text.length(), i + CHUNK));
            Log.i(TAG, "[" + n + "] " + part);
            n++;
        }
        Log.i(TAG, "end chunks=" + n + " len=" + text.length());
        return n;
    }

    /** 落盘到 Download，返回可读路径（失败返回 null）。 */
    public static String saveToDownload(Context ctx, String text) {
        // Android 10+ 用 MediaStore，避免申请任何存储权限
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, FILE_NAME);
                cv.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    OutputStream os = ctx.getContentResolver().openOutputStream(uri, "w");
                    if (os != null) {
                        try {
                            os.write(text.getBytes(StandardCharsets.UTF_8));
                            os.flush();
                        } finally {
                            os.close();
                        }
                        return Environment.getExternalStorageDirectory().getAbsolutePath()
                                + "/" + Environment.DIRECTORY_DOWNLOADS + "/" + FILE_NAME;
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "MediaStore 写入失败: " + t);
            }
        }
        // 兜底：应用外部私有目录（adb 可拉，且无需权限）
        try {
            File dir = ctx.getExternalFilesDir(null);
            if (dir == null) return null;
            File f = new File(dir, FILE_NAME);
            FileOutputStream out = new FileOutputStream(f, false);
            try {
                out.write(text.getBytes(StandardCharsets.UTF_8));
                out.flush();
            } finally {
                out.close();
            }
            return f.getAbsolutePath();
        } catch (Throwable t) {
            Log.w(TAG, "私有目录写入失败: " + t);
            return null;
        }
    }

    /** 一次完成：采集 → logcat → 落盘。返回落盘路径或 null。 */
    public static String run(Context ctx) {
        String text = snapshot(ctx);
        toLogcat(text);
        String p = saveToDownload(ctx, text);
        Log.i(TAG, "saved=" + p);
        return p;
    }
}
