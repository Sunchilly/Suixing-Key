package com.changan.carctrl.engine.protocol;

import java.nio.charset.StandardCharsets;

/**
 * CSR 明文组装（对应 DkCore.buildCsrBody / wrapCsr 原生实现）。
 * 仅做 TLV 拼接，不做 RSA 签名（RSA 交给 CyWall/Android 标准库）。
 */
public final class CsrCodec {
    private CsrCodec() {
    }

    /**
     * buildCsrBody(byte[] arr, String s1, String s2, String s3, long t1, long t2)
     * 输出布局：
     *   82 01 03 83 | LenEnc(len(s3)) | s3
     *   84 01 7f 87 01 00 85 04 | BE32(t1) | 86 04 | BE32(t2) | 88 00
     *   89 | LenEnc(len(s1)) | s1
     *   8a | LenEnc(len(s2)) | s2
     *   8d | LenEnc(arr.len) | arr
     */
    public static byte[] buildCsrBody(byte[] arr, String s1, String s2, String s3, long t1, long t2) {
        if (arr == null || s1 == null || s2 == null || s3 == null) {
            return null;
        }
        byte[] b1 = s1.getBytes(StandardCharsets.UTF_8);
        byte[] b2 = s2.getBytes(StandardCharsets.UTF_8);
        byte[] b3 = s3.getBytes(StandardCharsets.UTF_8);
        int cap = 4 + lenEncSize(b3.length) + b3.length + 21 + lenEncSize(b1.length) + b1.length
                + 1 + lenEncSize(b2.length) + b2.length + 1 + lenEncSize(arr.length) + arr.length;
        byte[] out = new byte[cap];
        int pos = 0;
        // 头部 82 01 03 83
        out[pos++] = (byte) 0x82;
        out[pos++] = 0x01;
        out[pos++] = 0x03;
        out[pos++] = (byte) 0x83;
        // s3（原生首段实际写入 s3，长度参与编码）
        pos = writeLen(out, pos, b3.length);
        System.arraycopy(b3, 0, out, pos, b3.length);
        pos += b3.length;
        // 固定块 + 时间戳
        byte[] fixed = {(byte) 0x84, 0x01, 0x7f, (byte) 0x87, 0x01, 0x00, (byte) 0x85, 0x04};
        System.arraycopy(fixed, 0, out, pos, 8);
        pos += 8;
        putBe32(out, pos, (int) t1);
        pos += 4;
        out[pos++] = (byte) 0x86;
        out[pos++] = 0x04;
        putBe32(out, pos, (int) t2);
        pos += 4;
        out[pos++] = (byte) 0x88;
        out[pos++] = 0x00;
        // s1
        out[pos++] = (byte) 0x89;
        pos = writeLen(out, pos, b1.length);
        System.arraycopy(b1, 0, out, pos, b1.length);
        pos += b1.length;
        // s2
        out[pos++] = (byte) 0x8a;
        pos = writeLen(out, pos, b2.length);
        System.arraycopy(b2, 0, out, pos, b2.length);
        pos += b2.length;
        // 0x8d + arr
        out[pos++] = (byte) 0x8d;
        pos = writeLen(out, pos, arr.length);
        System.arraycopy(arr, 0, out, pos, arr.length);
        pos += arr.length;
        return pos == cap ? out : java.util.Arrays.copyOf(out, pos);
    }

    /**
     * wrapCsr(byte[] a, byte[] b)
     * inner = a | 5f 37 | LenEnc(len(b)) | b
     * out   = 7f 20 | LenEnc(len(inner)) | inner
     */
    public static byte[] wrapCsr(byte[] a, byte[] b) {
        if (a == null || b == null) {
            return null;
        }
        int innerLen = a.length + 2 + lenEncSize(b.length) + b.length;
        int total = 2 + lenEncSize(innerLen) + innerLen;
        byte[] out = new byte[total];
        out[0] = 0x7f;
        out[1] = 0x20;
        int pos = writeLen(out, 2, innerLen);
        System.arraycopy(a, 0, out, pos, a.length);
        pos += a.length;
        out[pos++] = 0x5f;
        out[pos++] = 0x37;
        pos = writeLen(out, pos, b.length);
        System.arraycopy(b, 0, out, pos, b.length);
        pos += b.length;
        return pos == total ? out : java.util.Arrays.copyOf(out, pos);
    }

    private static int lenEncSize(int len) {
        if (len < 0x80) {
            return 1;
        }
        if (len < 0x100) {
            return 2;
        }
        return 3;
    }

    /** DER 风格长度编码：<0x80 单字节；<0x100 用 81+1B；其余 82+2B(BE)。返回写入后的新位置。 */
    private static int writeLen(byte[] out, int pos, int len) {
        if (len < 0x80) {
            out[pos++] = (byte) (len & 0xff);
        } else if (len < 0x100) {
            out[pos++] = (byte) 0x81;
            out[pos++] = (byte) (len & 0xff);
        } else {
            out[pos++] = (byte) 0x82;
            out[pos++] = (byte) ((len >>> 8) & 0xff);
            out[pos++] = (byte) (len & 0xff);
        }
        return pos;
    }

    private static void putBe32(byte[] buf, int off, int v) {
        buf[off] = (byte) ((v >>> 24) & 0xff);
        buf[off + 1] = (byte) ((v >>> 16) & 0xff);
        buf[off + 2] = (byte) ((v >>> 8) & 0xff);
        buf[off + 3] = (byte) (v & 0xff);
    }
}
