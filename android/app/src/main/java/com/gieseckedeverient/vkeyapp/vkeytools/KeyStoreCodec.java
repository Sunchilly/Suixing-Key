package com.gieseckedeverient.vkeyapp.vkeytools;

import android.util.Base64;

import java.nio.charset.StandardCharsets;

import com.changan.carctrl.key.DigitalKeyMaterial;

/**
 * CHANVK1 材料编解码。
 * 9 段顺序（we0 / DigitalKeyMaterial 一致）：
 *   wrapkey | privkey | kcom | krIndex | discval | serialNumber | personId | cyWallId | cert
 */
public final class KeyStoreCodec {
    private KeyStoreCodec() {
    }

    public static String encodeChanVk1(String wrap, String priv, String kcom, String krIndex,
                                       String discval, String sn, String personId,
                                       String cyWallId, String cert) {
        String raw = String.join("|",
                nz(wrap), nz(priv), nz(kcom), nz(krIndex), nz(discval),
                nz(sn), nz(personId), nz(cyWallId), nz(cert));
        return DigitalKeyMaterial.PREFIX
                + Base64.encodeToString(raw.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
