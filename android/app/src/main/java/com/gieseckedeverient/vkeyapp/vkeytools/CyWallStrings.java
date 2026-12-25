package com.gieseckedeverient.vkeyapp.vkeytools;

import io.github.aw1y2z.changan.data.DkCore;

/** libdkcore.so 内置字符串表的 Java 访问（带缓存、native 不可用时给保守默认值）。 */
public final class CyWallStrings {
    private static final String[] CACHE = new String[64];

    private CyWallStrings() {
    }

    public static String str(int i) {
        if (i < 0 || i >= CACHE.length) return "";
        String s = CACHE[i];
        if (s != null) return s;
        try {
            s = DkCore.INSTANCE.str(i);
        } catch (Throwable t) {
            s = null;
        }
        if (s == null) s = fallback(i);
        CACHE[i] = s;
        return s;
    }

    public static boolean isNativeReady() {
        return DkCore.isLoaded();
    }

    private static String fallback(int i) {
        switch (i) {
            case 13: return "license-prod.cywall";
            case 44: return "com.example.vendorapp";
            case 47: return "dck3.iov.changan.com.cn";
            case 48: return "/vkey/appsvr/appsvr/v2/";
            default: return "";
        }
    }
}
