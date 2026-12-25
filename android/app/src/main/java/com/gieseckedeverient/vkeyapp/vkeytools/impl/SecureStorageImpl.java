package com.gieseckedeverient.vkeyapp.vkeytools.impl;

import android.content.Context;
import java.io.File;

/**
 * CyWall native 库通过 JNI 反调的 Java 存储类。
 *
 * libcywall_wrapper.so 的 storageWrite/storageRead 在运行时会调用
 * com/gieseckedeverient/vkeyapp/vkeytools/impl/SecureStorageImpl 的
 * addSecureData(String,String) / getSecureDataString(String)。
 * v1.8.4 之所以没有该类也能工作，是因为那时依赖外部 dex；
 * v4.x 移除了该 dex，必须自行提供同名同签名的类，否则
 * storageWrite("cywallId", ...) 会抛 ClassNotFoundException。
 *
 * 逻辑：SharedPreferences(cywall_store) 持久化，
 * filesDir/storage_stub 存在时进入 stub 模式（不落盘）。
 */
public final class SecureStorageImpl {
    private static final String PREF = "cywall_store";
    private static volatile Context sCtx = null;
    private static volatile boolean stubChecked = false;
    private static volatile boolean stubMode = false;

    private SecureStorageImpl() {
    }

    public static void attach(Context context) {
        if (context != null) {
            sCtx = context.getApplicationContext();
            stubChecked = false;
        }
    }

    public static void addSecureData(String key, String value) {
        if (stub() || sCtx == null || key == null || value == null) {
            return;
        }
        sCtx.getSharedPreferences(PREF, 0).edit().putString(key, value).apply();
    }

    public static String getSecureDataString(String key) {
        if (stub() || sCtx == null || key == null) {
            return null;
        }
        return sCtx.getSharedPreferences(PREF, 0).getString(key, null);
    }

    public static String[] storedKeys() {
        return sCtx == null ? new String[0]
                : sCtx.getSharedPreferences(PREF, 0).getAll().keySet().toArray(new String[0]);
    }

    public static void clearAll() {
        if (sCtx != null) {
            sCtx.getSharedPreferences(PREF, 0).edit().clear().apply();
        }
    }

    private static boolean stub() {
        Context context;
        if (!stubChecked && (context = sCtx) != null) {
            stubMode = new File(context.getFilesDir(), "storage_stub").exists();
            stubChecked = true;
        }
        return stubMode;
    }
}
