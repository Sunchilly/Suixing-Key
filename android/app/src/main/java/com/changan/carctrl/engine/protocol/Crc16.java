package com.changan.carctrl.engine.protocol;

/* loaded from: C:\Users\Administrator\WorkBuddy\2026-12-15-10-30-09\work\restore\v184_dex\classes.dex */
public final class Crc16 {
    private static final int INIT = 65535;
    private static final int POLY = 33800;
    private static final int XOROUT = 65535;

    private Crc16() {
    }

    public static int crc16(byte[] bArr, int i, int i2) {
        int i3;
        if (bArr == null || i2 <= 0 || i < 0 || (i3 = i2 + i) > bArr.length) {
            return -1;
        }
        int i4 = 65535;
        while (i < i3) {
            i4 ^= bArr[i] & 255;
            for (int i5 = 0; i5 < 8; i5++) {
                int i6 = i4 & 1;
                i4 >>>= 1;
                if (i6 != 0) {
                    i4 ^= POLY;
                }
            }
            i++;
        }
        return (i4 ^ 65535) & 65535;
    }

    public static int crc16(byte[] bArr) {
        return crc16(bArr, 0, bArr == null ? 0 : bArr.length);
    }

    public static void putLe16(byte[] bArr, int i, int i2) {
        bArr[i] = (byte) (i2 & 255);
        bArr[i + 1] = (byte) ((i2 >>> 8) & 255);
    }

    public static void putBe16(byte[] bArr, int i, int i2) {
        bArr[i] = (byte) ((i2 >>> 8) & 255);
        bArr[i + 1] = (byte) (i2 & 255);
    }
}
