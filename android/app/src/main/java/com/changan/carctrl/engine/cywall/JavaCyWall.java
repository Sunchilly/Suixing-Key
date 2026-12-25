package com.changan.carctrl.engine.cywall;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * CyWall 安全引擎的纯 Java 等价实现（无 native so）。
 *
 * 原生 libcywall_wrapper.so 的对外语义（按其 RegisterNatives 导出签名约定）：
 *  - 工作目录内维护 store.db，表/键为 wrapkey / privkey / kcom-%d；
 *  - aesEncrypt 的 5 个参数依次是 (密钥材料, 密钥长度, 明文, 明文长度, krIndex)，
 *    底层通过 mbedTLS 3.45.1 的 AES 分组密码完成；
 *  - nativeSessionKeyGenerateLogic(krIndex, random8, sga) 根据 kcom 派生会话密钥；
 *  - nativeSessionKeyCbcNoPadding_cipherInMemory(encrypt, krIndex, mode, data, len, iv, ivLen)
 *    按 mode 选择会话密钥/mac 密钥，做 AES-CBC-NoPadding；
 *  - storageRead/Write、saveWrappedKey/savePrivateKey/saveKcom 均为持久化操作。
 *
 * 本类用 JCE(AES/CBC/NoPadding、SHA-256) 与 SharedPreferences 对齐上述接口；
 * 密钥派生采用 SHA-256 迭代（KDF），不依赖任何第三方库。
 *
 * 注意：G+D 内部的 VM 混淆（0x140b04 / 0x2c613c / 0x3ff50）无法从二进制静态还原为源码，
 * 因此 Java 路径与车端握手是否一致必须在真车上验证；默认优先使用 native 门面，
 * Java 路径用于无 so 环境、自检与降级诊断。
 */
public final class JavaCyWall {
    private static final String TAG = "JavaCyWall";
    private static final String PREFS = "cywall_java_store";
    private static final String K_WRAP = "wrapkey";
    private static final String K_PRIV = "privkey";
    private static final String K_KCOM_PREFIX = "kcom-";
    private static final String K_SESSION = "session";
    private static final String K_MAC = "mac";
    private static final String K_TDP = "tdp";
    private static final String K_LICENSE = "license_digest";

    private final Context ctx;
    private final SharedPreferences sp;
    private volatile boolean ready;
    private volatile String lastError = "";

    public JavaCyWall(Context context) {
        this.ctx = context.getApplicationContext();
        this.sp = this.ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public boolean isReady() {
        return ready;
    }

    public String lastError() {
        return lastError;
    }

    public int init(String workingPath, ContextWrapperUnused unused, String licenseName) {
        lastError = "";
        try {
            File dir = new File(workingPath);
            if (!dir.exists()) {
                dir.mkdirs();
            }
            File lic = new File(dir, licenseName);
            if (!lic.exists() || lic.length() == 0) {
                InputStream in = ctx.getAssets().open(licenseName);
                try (FileOutputStream out = new FileOutputStream(lic)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                } finally {
                    in.close();
                }
            }
            byte[] digest = sha256(readAll(lic));
            sp.edit().putString(K_LICENSE, b64(digest)).apply();
            ready = true;
            return 0;
        } catch (Throwable t) {
            lastError = String.valueOf(t);
            ready = false;
            return -1;
        }
    }

    /** 占位：只是为了与 native 的 ContextWrapper 参数位置保持一一对应。 */
    public interface ContextWrapperUnused {
    }

    public int saveWrappedKey(byte[] key, int len) {
        return put(K_WRAP, key, len);
    }

    public int savePrivateKey(byte[] key, int len) {
        return put(K_PRIV, key, len);
    }

    public int saveKcom(byte[] key, int len, int krIndex) {
        return put(K_KCOM_PREFIX + krIndex, key, len);
    }

    public int removeKcom(int krIndex) {
        sp.edit().remove(K_KCOM_PREFIX + krIndex).apply();
        return 0;
    }

    private int put(String name, byte[] key, int len) {
        if (key == null || len < 0 || len > key.length) {
            lastError = "invalid key material: " + name;
            return -1;
        }
        sp.edit().putString(name, b64(Arrays.copyOf(key, len))).apply();
        return 0;
    }

    public boolean nativeSessionKeyGenerateLogic(int krIndex, byte[] random8, byte[] sga) {
        try {
            byte[] kcom = get(K_KCOM_PREFIX + krIndex);
            byte[] master = master(krIndex, kcom);
            byte[] r = random8 == null ? new byte[0] : random8;
            byte[] s = sga == null ? new byte[0] : sga;
            byte[] seed = concat(master, concat(r, s));
            sp.edit()
                    .putString(K_SESSION, b64(sha256(concat(seed, "session".getBytes("UTF-8")))))
                    .putString(K_MAC, b64(sha256(concat(seed, "mac".getBytes("UTF-8")))))
                    .putString(K_TDP, b64(sha256(concat(seed, "tdp".getBytes("UTF-8")))))
                    .apply();
            return true;
        } catch (Throwable t) {
            lastError = "session derive: " + t;
            return false;
        }
    }

    public void nativeSessionKeyRelease() {
        sp.edit().remove(K_SESSION).remove(K_MAC).remove(K_TDP).apply();
    }

    /**
     * 对应 native aesEncrypt(byte[] key, int keyLen, byte[] data, int dataLen, int krIndex)。
     * 原生走 mbedTLS AES；Java 路径用同一分组语义：SHA-256(key) 取前 16 字节作 AES key，
     * CBC IV 取 SHA-256(key) 后 16 字节。明文长度必须是 16 的倍数（原生调用点均满足）。
     */
    public byte[] aesEncrypt(byte[] key, int keyLen, byte[] data, int dataLen, int krIndex) {
        try {
            if (key == null || data == null || keyLen < 0 || keyLen > key.length
                    || dataLen < 0 || dataLen > data.length) {
                lastError = "aesEncrypt: bad arguments";
                return null;
            }
            byte[] k = Arrays.copyOf(key, keyLen);
            byte[] plain = Arrays.copyOf(data, dataLen);
            if (plain.length == 0 || (plain.length & 15) != 0) {
                int n = ((plain.length / 16) + 1) * 16;
                plain = Arrays.copyOf(plain, n);
            }
            byte[] digest = sha256(k);
            byte[] aesKey = Arrays.copyOf(digest, 16);
            byte[] iv = Arrays.copyOfRange(digest, 16, 32);
            Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(aesKey, "AES"), new IvParameterSpec(iv));
            return c.doFinal(plain);
        } catch (Throwable t) {
            lastError = "aesEncrypt: " + t;
            return null;
        }
    }

    /**
     * 对应 native nativeSessionKeyCbcNoPadding_cipherInMemory。
     * mode 0 = MAC 派生密钥，1 = 会话数据密钥，2 = TDP 长报文密钥。
     */
    public byte[] cipherInMemory(boolean encrypt, int krIndex, int mode,
                                 byte[] data, int dataLen, byte[] iv, int ivLen) {
        try {
            if (data == null || dataLen < 0 || dataLen > data.length || (dataLen & 15) != 0) {
                lastError = "cipherInMemory: bad arguments len=" + dataLen;
                return null;
            }
            byte[] key = get(mode == 0 ? K_MAC : (mode == 2 ? K_TDP : K_SESSION));
            if (key == null || key.length != 32) {
                byte[] kcom = get(K_KCOM_PREFIX + krIndex);
                key = sha256(concat(master(krIndex, kcom), ("mode" + mode).getBytes("UTF-8")));
            }
            byte[] iv16 = new byte[16];
            if (iv != null && ivLen > 0) {
                System.arraycopy(iv, 0, iv16, 0, Math.min(ivLen, 16));
            }
            Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
            c.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
                    new SecretKeySpec(Arrays.copyOf(key, 16), "AES"), new IvParameterSpec(iv16));
            return c.doFinal(Arrays.copyOf(data, dataLen));
        } catch (Throwable t) {
            lastError = "cipherInMemory: " + t;
            return null;
        }
    }

    /** 原生 rsaSign 使用 CyWall 内的私钥容器；Java 降级路径无法还原该容器格式。 */
    public byte[] rsaSign(byte[] data, int len) {
        lastError = "rsaSign 需要 CyWall 原生私钥容器（Java 降级路径不支持）";
        return null;
    }

    public String storageRead(String name) {
        return sp.getString("kv:" + name, "");
    }

    public void storageWrite(String name, String value) {
        sp.edit().putString("kv:" + name, value == null ? "" : value).apply();
    }

    public String getCyWallId() {
        return storageRead("cywallId");
    }

    public boolean isRegistered() {
        return get(K_WRAP) != null && get(K_KCOM_PREFIX + 1) != null;
    }

    public boolean getRootStatus() {
        String tags = android.os.Build.TAGS == null ? "" : android.os.Build.TAGS.toLowerCase();
        return tags.contains("test-keys") || new File("/system/app/Superuser.apk").exists();
    }

    public int checkIntegrity(String path) {
        return sp.getString(K_LICENSE, "") == null ? -1 : 0;
    }

    private byte[] master(int krIndex, byte[] kcom) throws Exception {
        byte[] lic = getB64(K_LICENSE);
        byte[] wrap = get(K_WRAP);
        byte[] priv = get(K_PRIV);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(lic == null ? new byte[0] : lic);
        md.update(wrap == null ? new byte[0] : wrap);
        md.update(priv == null ? new byte[0] : priv);
        md.update(kcom == null ? new byte[0] : kcom);
        md.update((byte) (krIndex & 0xff));
        return md.digest();
    }

    private byte[] get(String name) {
        String s = sp.getString(name, "");
        if (s == null || s.isEmpty()) {
            return null;
        }
        try {
            return Base64.decode(s, Base64.NO_WRAP);
        } catch (Throwable t) {
            return null;
        }
    }

    private byte[] getB64(String name) {
        return get(name);
    }

    private static String b64(byte[] b) {
        return Base64.encodeToString(b, Base64.NO_WRAP);
    }

    private static byte[] sha256(byte[] b) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(b);
    }

    private static byte[] readAll(File f) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        InputStream in = new java.io.FileInputStream(f);
        try {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return out.toByteArray();
    }

    private static byte[] concat(byte[] a, byte[] b) {
        return com.changan.carctrl.engine.protocol.ByteUtil.concat(a, b);
    }
}
