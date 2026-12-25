package com.changan.carctrl.keynative;

import android.content.ContextWrapper;

/**
 * 本类是我们自己实现的 CyWall JNI 门面：类名/方法签名与 G+D libcywall_wrapper.so 的
 * RegisterNatives 表严格一致，因此不再需要外部 dex。
 *
 * 所有应用侧调用统一经 com.changan.carctrl.engine.cywall.CyWall 转发；
 * CyWall 会在 native 库不可用时自动切到纯 Java 实现。
 */
public final class CYWALLController {
    private static boolean loaded;
    private static String loadError;

    static {
        try {
            System.loadLibrary("cywall_wrapper");
            loaded = true;
        } catch (Throwable t) {
            loadError = String.valueOf(t);
            loaded = false;
        }
    }

    public CYWALLController() {
    }

    public static boolean isLoaded() {
        return loaded;
    }

    public static String loadError() {
        return loadError;
    }

    public native int CYWALLWrapperInit(String str, ContextWrapper contextWrapper, String str2);

    public native String CYWALLWrapperGetVersion();

    public native String CYWALLWrapperGetBuildVersion();

    public native String CYWALLWrapperGetCYWALLId();

    public native boolean CYWALLWrapperIsRegistered();

    public native boolean CYWALLWrapperGetRootStatus();

    public native int CYWALLWrapperCheckIntegrity(String str);

    public native int CYWALLWrapperRegister(String str);

    public native int CYWALLWrapperReset();

    public native int CYWALLWrapperDestroy();

    public native byte[] CYWALLWrapperGetNonce();

    public native byte[] CYWALLWrapperEncryptBuffer(byte[] bArr);

    public native byte[] CYWALLWrapperDecryptBuffer(byte[] bArr);

    public native int CYWALLWrapperStorageCreate(String str);

    public native int CYWALLWrapperStorageDelete(String str);

    public native int CYWALLWrapperStorageDeleteEntry(String str, String str2);

    public native byte[] CYWALLWrapperStorageRead(String str, String str2);

    public native int CYWALLWrapperStorageWrite(String str, String str2, byte[] bArr);

    /**
     * 与原生签名一致：bArr=密钥材料，i=密钥长度，bArr2=明文，i2=明文长度，i3=krIndex。
     * 原生实现使用 mbedTLS 的 AES（参见 PROTOCOL_SPEC.md 的 CyWall 章节）。
     */
    public native byte[] aesEncrypt(byte[] bArr, int i, byte[] bArr2, int i2, int i3);

    public native boolean nativeIsValidPackageName(String str);

    public native boolean nativeSessionKeyGenerateLogic(int i, byte[] bArr, byte[] bArr2);

    public native byte[] nativeSessionKeyCbcNoPadding_cipherInMemory(
            boolean z, int i, int i2, byte[] bArr, int i3, byte[] bArr2, int i4);

    public native void nativeSessionKeyRelease();

    public native String primeGetVersion();

    public native int saveKcom(byte[] bArr, int i, int i2);

    public native int removeKcom(int i);

    public native int savePrivateKey(byte[] bArr, int i);

    public native int saveWrappedKey(byte[] bArr, int i);

    public native byte[] rsaSign(byte[] bArr, int i);

    public native String storageRead(String str);

    public native void storageWrite(String str, String str2);
}
