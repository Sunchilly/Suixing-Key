package com.changan.carctrl.key;

import com.changan.carctrl.SxLog;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.util.Base64;
import android.util.Log;
import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

/* loaded from: C:\Users\Administrator\WorkBuddy\2026-12-15-10-30-09\work\restore\v184_dex\classes.dex */
public final class DigitalKeyRepository {
    private static final String FIELD_SEALED = "sealed";
    private static final String FIELD_SOURCE = "source";
    private static final String FIELD_UPDATED_AT = "updated_at";
    private static final String FIELD_NOT_BEFORE = "not_before";
    private static final String FIELD_NOT_AFTER = "not_after";
    /** 云端 CSR 申请时 notAfter-notBefore = 0x12cc0300 秒（10 年），本地据此判断钥匙是否到期。 */
    public static final long VALID_SECONDS = 0x12cc0300L;
    private static final int GCM_TAG_BITS = 128;
    private static final int IV_LENGTH = 12;
    private static final String KEY_ALIAS = "carctrl.digital_key.aes-gcm.v2";
    private static final String PREFS = "digital_key_repository";
    private static final String TAG = "DigitalKeyRepository";
    private final Context appContext;
    private final SharedPreferences prefs;

    public DigitalKeyRepository(Context context) {
        Context applicationContext = context.getApplicationContext();
        this.appContext = applicationContext;
        this.prefs = applicationContext.getSharedPreferences(PREFS, 0);
    }

    public synchronized DigitalKeyMaterial get() {
        migrateLegacyPlaintextIfNeeded();
        String string = this.prefs.getString(FIELD_SEALED, "");
        if (string == null || string.isEmpty()) {
            return null;
        }
        try {
            byte[] decode = Base64.decode(string, 2);
            if (decode.length <= IV_LENGTH) {
                return null;
            }
            byte[] copyOfRange = Arrays.copyOfRange(decode, 0, IV_LENGTH);
            byte[] copyOfRange2 = Arrays.copyOfRange(decode, IV_LENGTH, decode.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(2, getOrCreateSecretKey(), new GCMParameterSpec(GCM_TAG_BITS, copyOfRange));
            DigitalKeyMaterial fromChanVk1 = DigitalKeyMaterial.fromChanVk1(new String(cipher.doFinal(copyOfRange2), StandardCharsets.UTF_8));
            return fromChanVk1.isValid() ? fromChanVk1 : null;
        } catch (Throwable th) {
            Log.w(TAG, "解密数字钥匙失败", th);
            return null;
        }
    }

    public synchronized DigitalKeyMaterial importKey(String str, String str2) throws Exception {
        return importKey(str, str2, 0L, 0L);
    }

    /**
     * 导入钥匙并记录有效期。notBefore/notAfter 为 Unix 秒；传 0 时按当前时间 + 10 年兜底
     * （内置钥匙与无法从云端拿到确切有效期时使用）。
     */
    public synchronized DigitalKeyMaterial importKey(String str, String str2, long notBefore, long notAfter) throws Exception {
        DigitalKeyMaterial fromChanVk1;
        try {
            if (str == null) {
                throw new IllegalArgumentException("钥匙内容为空");
            }
            fromChanVk1 = DigitalKeyMaterial.fromChanVk1(str);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(1, getOrCreateSecretKey());
            byte[] iv = cipher.getIV();
            if (iv == null || iv.length != IV_LENGTH) {
                throw new IllegalStateException("加密向量生成失败");
            }
            byte[] doFinal = cipher.doFinal(fromChanVk1.toChanVk1().getBytes(StandardCharsets.UTF_8));
            byte[] bArr = new byte[iv.length + doFinal.length];
            System.arraycopy(iv, 0, bArr, 0, iv.length);
            System.arraycopy(doFinal, 0, bArr, iv.length, doFinal.length);
            long nowSec = System.currentTimeMillis() / 1000L;
            long nb = notBefore > 0 ? notBefore : nowSec;
            long na = notAfter > nb ? notAfter : nb + VALID_SECONDS;
            SharedPreferences.Editor putLong = this.prefs.edit()
                    .putString(FIELD_SEALED, Base64.encodeToString(bArr, 2))
                    .putLong(FIELD_UPDATED_AT, System.currentTimeMillis())
                    .putLong(FIELD_NOT_BEFORE, nb)
                    .putLong(FIELD_NOT_AFTER, na);
            if (str2 == null) {
                str2 = "imported";
            }
            putLong.putString(FIELD_SOURCE, str2).apply();
            clearLegacyPlaintext();
        } catch (Throwable th) {
            throw th;
        }
        return fromChanVk1;
    }

    /** 钥匙生效时间（Unix 秒）。没有记录时回退到导入时间。 */
    public synchronized long notBefore() {
        long nb = this.prefs.getLong(FIELD_NOT_BEFORE, 0L);
        if (nb > 0) return nb;
        long updated = this.prefs.getLong(FIELD_UPDATED_AT, 0L);
        return updated > 0 ? updated / 1000L : 0L;
    }

    /** 钥匙到期时间（Unix 秒）。 */
    public synchronized long notAfter() {
        long na = this.prefs.getLong(FIELD_NOT_AFTER, 0L);
        if (na > 0) return na;
        long nb = notBefore();
        return nb > 0 ? nb + VALID_SECONDS : 0L;
    }

    /** 是否到期；无有效期记录视为未到期（兼容老版本钥匙）。 */
    public synchronized boolean isExpired() {
        long na = notAfter();
        return na > 0 && System.currentTimeMillis() / 1000L > na;
    }

    /** 剩余天数；已到期返回负数，无记录返回 -1。 */
    public synchronized long daysLeft() {
        long na = notAfter();
        if (na <= 0) return -1L;
        return (na - System.currentTimeMillis() / 1000L) / 86400L;
    }

    public synchronized void clear() {
        this.prefs.edit()
                .remove(FIELD_SEALED).remove(FIELD_UPDATED_AT).remove(FIELD_SOURCE)
                .remove(FIELD_NOT_BEFORE).remove(FIELD_NOT_AFTER).apply();
        clearLegacyPlaintext();
    }

    public synchronized JSONObject status() {
        JSONObject jSONObject;
        jSONObject = new JSONObject();
        DigitalKeyMaterial digitalKeyMaterial = get();
        boolean z = true;
        try {
            jSONObject.put("has", digitalKeyMaterial != null);
            jSONObject.put("valid", digitalKeyMaterial != null && digitalKeyMaterial.isValid());
            jSONObject.put(FIELD_SOURCE, this.prefs.getString(FIELD_SOURCE, ""));
            jSONObject.put("updatedAt", this.prefs.getLong(FIELD_UPDATED_AT, 0L));
            long nb = notBefore(), na = notAfter();
            java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA);
            jSONObject.put("notBefore", nb);
            jSONObject.put("notAfter", na);
            jSONObject.put("validFrom", nb > 0 ? sdf.format(new java.util.Date(nb * 1000L)) : "");
            jSONObject.put("validUntil", na > 0 ? sdf.format(new java.util.Date(na * 1000L)) : "");
            jSONObject.put("daysLeft", daysLeft());
            jSONObject.put("expired", isExpired());
            if (digitalKeyMaterial != null) {
                jSONObject.put("krIndex", digitalKeyMaterial.krIndex);
                jSONObject.put("serialSuffix", digitalKeyMaterial.serialNumber.length() <= 4 ? "****" : digitalKeyMaterial.serialNumber.substring(digitalKeyMaterial.serialNumber.length() - 4));
                jSONObject.put("cyWallId", digitalKeyMaterial.maskedCyWallId());
                if (digitalKeyMaterial.certificate.isEmpty()) {
                    z = false;
                }
                jSONObject.put("hasCertificate", z);
                jSONObject.put("summary", digitalKeyMaterial.maskedSummary());
            }
        } catch (Exception e) {
            Log.w(TAG, "生成钥匙状态失败", e);
        }
        return jSONObject;
    }

    private SecretKey getOrCreateSecretKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        Key key = keyStore.getKey(KEY_ALIAS, null);
        if (key instanceof SecretKey) {
            return (SecretKey) key;
        }
        KeyGenerator keyGenerator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        keyGenerator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, 3).setKeySize(256).setBlockModes("GCM").setEncryptionPaddings("NoPadding").setRandomizedEncryptionRequired(true).build());
        return keyGenerator.generateKey();
    }

    private void migrateLegacyPlaintextIfNeeded() {
        String string;
        if ((this.prefs.getString(FIELD_SEALED, "") != null && !this.prefs.getString(FIELD_SEALED, "").isEmpty()) || (string = this.appContext.getSharedPreferences("vkey_store", 0).getString("material", "")) == null || !string.startsWith(DigitalKeyMaterial.PREFIX)) {
            return;
        }
        try {
            importKey(string, "legacy");
        } catch (Exception e) {
            Log.w(TAG, "迁移旧钥匙失败", e);
        }
    }

    private void clearLegacyPlaintext() {
        try {
            SharedPreferences sharedPreferences = this.appContext.getSharedPreferences("vkey_store", 0);
            String string = sharedPreferences.getString("material", "");
            if (string != null && string.startsWith(DigitalKeyMaterial.PREFIX)) {
                sharedPreferences.edit().remove("material").remove("cleared").apply();
            }
        } catch (Throwable th) { SxLog.quiet("DigitalKeyRepository", th); }
    }

}
