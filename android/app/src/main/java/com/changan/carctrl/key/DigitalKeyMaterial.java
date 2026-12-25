package com.changan.carctrl.key;

import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/* loaded from: C:\Users\Administrator\WorkBuddy\2026-12-15-10-30-09\work\restore\v184_dex\classes.dex */
public final class DigitalKeyMaterial {
    private static final int FIELD_COUNT = 9;
    public static final String PREFIX = "CHANVK1:";
    public final String certificate;
    public final String cyWallId;
    public final String discoveryValue;
    public final String kcom;
    public final int krIndex;
    public final String personId;
    public final String privateKey;
    public final String serialNumber;
    public final String wrapKey;

    private DigitalKeyMaterial(String str, String str2, String str3, int i, String str4, String str5, String str6, String str7, String str8) {
        this.wrapKey = str;
        this.privateKey = str2;
        this.kcom = str3;
        this.krIndex = i;
        this.discoveryValue = str4;
        this.serialNumber = str5;
        this.personId = str6;
        this.cyWallId = str7;
        this.certificate = str8;
    }

    public static DigitalKeyMaterial fromChanVk1(String str) {
        if (str == null) {
            throw new IllegalArgumentException("钥匙内容为空");
        }
        String trim = str.trim();
        if (!trim.startsWith(PREFIX)) {
            throw new IllegalArgumentException("不是有效的 CHANVK1 钥匙");
        }
        String replaceAll = trim.substring(PREFIX.length()).replaceAll("\\s", "");
        if (replaceAll.isEmpty()) {
            throw new IllegalArgumentException("钥匙内容为空");
        }
        try {
            String[] split = new String(Base64.decode(replaceAll, 2), StandardCharsets.UTF_8).split("\\|", -1);
            if (split.length != FIELD_COUNT) {
                throw new IllegalArgumentException("钥匙字段数量不正确：" + split.length);
            }
            try {
                DigitalKeyMaterial digitalKeyMaterial = new DigitalKeyMaterial(split[0].trim(), split[1].trim(), split[2].trim(), Integer.parseInt(split[3].trim()), split[4].trim(), split[5].trim(), split[6].trim(), split[7].trim(), split[8].trim());
                if (!digitalKeyMaterial.isValid()) {
                    throw new IllegalArgumentException("钥匙必要字段不完整");
                }
                return digitalKeyMaterial;
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("钥匙索引格式错误", e);
            }
        } catch (IllegalArgumentException e2) {
            throw new IllegalArgumentException("钥匙 Base64 格式错误", e2);
        }
    }

    public static DigitalKeyMaterial signingSeed(String str) {
        if (str == null) {
            str = "";
        }
        return new DigitalKeyMaterial("", "", "", 0, "", "", "", str, "");
    }

    public boolean isValid() {
        return (this.wrapKey.isEmpty() || this.kcom.isEmpty() || this.krIndex < 0 || this.discoveryValue.isEmpty() || this.serialNumber.isEmpty() || this.personId.isEmpty() || this.cyWallId.isEmpty()) ? false : true;
    }

    public String toChanVk1() {
        return PREFIX + Base64.encodeToString(DigitalKeyMaterial$$ExternalSyntheticBackport0.m("|", new CharSequence[]{this.wrapKey, this.privateKey, this.kcom, String.valueOf(this.krIndex), this.discoveryValue, this.serialNumber, this.personId, this.cyWallId, this.certificate}).getBytes(StandardCharsets.UTF_8), 2);
    }

    public String maskedSummary() {
        String str = "****";
        if (this.serialNumber.length() > 4) {
            String str2 = this.serialNumber;
            str = "****" + str2.substring(str2.length() - 4);
        }
        return "钥匙索引 " + this.krIndex + " · 序号 " + str;
    }

    public String maskedCyWallId() {
        if (this.cyWallId.length() <= 8) {
            return "********";
        }
        String substring = this.cyWallId.substring(0, 4);
        String str = this.cyWallId;
        return substring + "********" + str.substring(str.length() - 4);
    }

    public String toString() {
        return "DigitalKeyMaterial{krIndex=" + this.krIndex + ", serialNumber=" + maskMiddle(this.serialNumber) + ", cyWallId=" + maskMiddle(this.cyWallId) + ", hasCertificate=" + (!this.certificate.isEmpty()) + "}";
    }

    private static String maskMiddle(String str) {
        if (str == null || str.isEmpty()) {
            return "";
        }
        if (str.length() <= 4) {
            return "****";
        }
        return str.substring(0, 2) + "***" + str.substring(str.length() - 2);
    }

    public static String normalizeCommand(String str) {
        return str == null ? "" : str.trim().toUpperCase(Locale.ROOT).replace("-", "_").replace(" ", "_");
    }
}
