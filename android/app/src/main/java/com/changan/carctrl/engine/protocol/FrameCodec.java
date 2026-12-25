package com.changan.carctrl.engine.protocol;

import java.util.Arrays;

/**
 * BLE 帧编解码（逐函数对应 libdkcore.so 的 DkCore 原生实现）。
 *
 * 所有 frame* 方法最终都走 wrapFrame：外层包 = 55 AA | seq | len(2,BE) | tag(2,BE) | inner | crc16(LE)。
 * 与原 so 比对时注意：seq 是全局递增状态，初始值 0x21，每次 wrapFrame 自增；比对前两端都要 resetSeq()。
 */
public final class FrameCodec {
    private static final Object SEQ_LOCK = new Object();
    private static int seq = 0x21;

    // 常量表（来自 libdkcore.so .rodata）
    private static final byte[] SELECT_AID = {
            0x04, 0x00, 0x0a, (byte) 0xd2, 0x76, 0x00, 0x01, 0x18, 0x53, 0x47, 0x41, 0x00, 0x01
    };
    private static final int[] AUTH_TAGS = {0x0093, 0x0081, 0x0082, 0x0085, 0x5f37};

    private FrameCodec() {
    }

    /** 重置帧序号为 0x21（对应 DkCore.resetSeq）。 */
    public static void resetSeq() {
        synchronized (SEQ_LOCK) {
            seq = 0x21;
        }
    }

    /**
     * 外层帧封装。tag 取低 16 位，长度字段 = innerLen + 4。
     */
    public static byte[] wrapFrame(int tag, byte[] payload, int len) {
        if (payload == null || len < 0 || len > payload.length) {
            return null;
        }
        byte[] out = new byte[len + 9];
        int s;
        synchronized (SEQ_LOCK) {
            s = seq;
            seq = seq + 1;
        }
        out[0] = 0x55;
        out[1] = (byte) 0xaa;
        out[2] = (byte) (s & 0xff);
        int l = (len + 4) & 0xffff;
        out[3] = (byte) ((l >>> 8) & 0xff);
        out[4] = (byte) (l & 0xff);
        out[5] = (byte) ((tag >>> 8) & 0xff);
        out[6] = (byte) (tag & 0xff);
        System.arraycopy(payload, 0, out, 7, len);
        int crc = Crc16.crc16(out, 2, len + 5);
        out[len + 7] = (byte) (crc & 0xff);
        out[len + 8] = (byte) ((crc >>> 8) & 0xff);
        return out;
    }

    /** frameSelectAid(): 固定 13 字节 Select AID 负载，tag=0x00A4。 */
    public static byte[] frameSelectAid() {
        return wrapFrame(0x00a4, SELECT_AID, SELECT_AID.length);
    }

    /** frameStoreData(long): tag=0x80E2，内层 10 字节。 */
    public static byte[] frameStoreData(long v) {
        byte[] inner = new byte[10];
        inner[0] = (byte) 0x88;
        inner[1] = 0x00;
        inner[2] = 0x07;
        inner[3] = 0x5f;
        inner[4] = 0x26;
        inner[5] = 0x04;
        putBe32(inner, 6, (int) v);
        return wrapFrame(0x80e2, inner, inner.length);
    }

    /** frameStoreChunk(int, int, byte[]): tag=0x80E2，内层 [a, b, len] + data；data 长度 1..240。 */
    public static byte[] frameStoreChunk(int a, int b, byte[] data) {
        if (data == null) {
            return null;
        }
        int len = data.length;
        if (len < 1 || len > 240) {
            return null;
        }
        byte[] inner = new byte[len + 3];
        inner[0] = (byte) (a & 0xff);
        inner[1] = (byte) (b & 0xff);
        inner[2] = (byte) (len & 0xff);
        System.arraycopy(data, 0, inner, 3, len);
        return wrapFrame(0x80e2, inner, inner.length);
    }

    /**
     * frameAuth(int x, byte[] a1..a5): tag=0x0082。
     * 内层 = 82 | (x<<4) | total | 五段 TLV：
     *   [0..3] 各段 = tagByte(0x93/0x81/0x82/0x85) | len | data
     *   [4]    = 0x5F 0x37 | len | data
     */
    public static byte[] frameAuth(int x, byte[] a1, byte[] a2, byte[] a3, byte[] a4, byte[] a5) {
        byte[][] arrs = {a1, a2, a3, a4, a5};
        int total = 0;
        for (int i = 0; i < 5; i++) {
            byte[] arr = arrs[i];
            if (arr == null) {
                return null;
            }
            int l = arr.length;
            if (l < 1 || l > 200) {
                return null;
            }
            if (total + l + 7 > 640) {
                return null;
            }
            total += l + (i == 4 ? 3 : 2);
        }
        byte[] inner = new byte[total + 3];
        inner[0] = (byte) 0x83;
        inner[1] = (byte) ((x << 4) & 0xff);
        inner[2] = (byte) (total & 0xff);
        int pos = 3;
        for (int i = 0; i < 5; i++) {
            byte[] arr = arrs[i];
            int l = arr.length;
            if (i == 4) {
                inner[pos++] = (byte) ((AUTH_TAGS[4] >>> 8) & 0xff);
                inner[pos++] = (byte) (AUTH_TAGS[4] & 0xff);
            } else {
                inner[pos++] = (byte) (AUTH_TAGS[i] & 0xff);
            }
            inner[pos++] = (byte) (l & 0xff);
            System.arraycopy(arr, 0, inner, pos, l);
            pos += l;
        }
        return wrapFrame(0x0082, inner, inner.length);
    }

    /**
     * 官方 SDK 的 MCU 激活负载（对应 native `mcuActivate16()`，16 字节）：
     * 05 0E | 毫秒时间戳(8, BE) | 61 62 63 69("abci") | 00 00。
     * 实际发送要用 {@link #frameHeartbeat(byte[])} 包一层（二者外层 tag 相同 0x2A23）。
     */
    public static byte[] mcuActivate16() {
        byte[] p = new byte[16];
        p[0] = 0x05;
        p[1] = 0x0e;
        putBe64(p, 2, System.currentTimeMillis());
        p[10] = 0x61;
        p[11] = 0x62;
        p[12] = 0x63;
        p[13] = 0x69;
        return p;
    }

    /**
     * 官方 SDK 的心跳负载（对应 native `heartbeat16(a,b,c)`，16 字节）：
     * 01 0E | 毫秒时间戳(8, BE) | 01 01 | a b c | 00。
     */
    public static byte[] heartbeat16(int a, int b, int c) {
        byte[] p = new byte[16];
        p[0] = 0x01;
        p[1] = 0x0e;
        putBe64(p, 2, System.currentTimeMillis());
        p[10] = 0x01;
        p[11] = 0x01;
        p[12] = (byte) a;
        p[13] = (byte) b;
        p[14] = (byte) c;
        return p;
    }

    private static void putBe64(byte[] b, int off, long v) {
        for (int i = 0; i < 8; i++) {
            b[off + i] = (byte) ((v >>> ((7 - i) * 8)) & 0xff);
        }
    }

    /** frameHeartbeat(byte[16]): tag=0x2A23，内层 24 字节。 */
    public static byte[] frameHeartbeat(byte[] payload) {
        if (payload == null || payload.length != 16) {
            return null;
        }
        byte[] inner = new byte[24];
        inner[0] = 0x01;
        inner[1] = 0x15;
        inner[2] = (byte) 0x80;
        inner[3] = 0x12;
        inner[4] = (byte) 0x80;
        inner[5] = 0x00;
        inner[6] = 0x10;
        System.arraycopy(payload, 0, inner, 7, 16);
        inner[23] = 0x23;
        return wrapFrame(0x2a23, inner, inner.length);
    }

    /** frameCmd(int cmd, byte[] data): 直接 wrapFrame(cmd, data)；data 长度 1..400。 */
    public static byte[] frameCmd(int cmd, byte[] data) {
        if (data == null) {
            return null;
        }
        int len = data.length;
        if (len < 1 || len > 400) {
            return null;
        }
        return wrapFrame(cmd, data, len);
    }

    /** frameControl(byte[]): tag=0x2A23，内层 = 01 35 80 12 80 00 30 | data | 23；data 长度 1..400。 */
    public static byte[] frameControl(byte[] data) {
        if (data == null) {
            return null;
        }
        int len = data.length;
        if (len < 1 || len > 400) {
            return null;
        }
        byte[] inner = new byte[len + 8];
        inner[0] = 0x01;
        inner[1] = 0x35;
        inner[2] = (byte) 0x80;
        inner[3] = 0x12;
        inner[4] = (byte) 0x80;
        inner[5] = 0x00;
        inner[6] = 0x30;
        System.arraycopy(data, 0, inner, 7, len);
        inner[len + 7] = 0x23;
        return wrapFrame(0x2a23, inner, inner.length);
    }

    /** frameOperate(byte[] data, byte[8] mac): tag=0x8070，内层 = 80 00 18 | data | mac。 */
    public static byte[] frameOperate(byte[] data, byte[] mac) {
        if (data == null || mac == null) {
            return null;
        }
        int len = data.length;
        if (len < 1 || len > 256 || mac.length != 8) {
            return null;
        }
        byte[] inner = new byte[len + 11];
        inner[0] = (byte) 0x80;
        inner[1] = 0x00;
        inner[2] = 0x18;
        System.arraycopy(data, 0, inner, 3, len);
        System.arraycopy(mac, 0, inner, 3 + len, 8);
        return wrapFrame(0x8070, inner, inner.length);
    }

    /** frameU2f(byte[] data, byte[8] mac): tag=0x8074，内层 = 00 00 (len+8) | data | mac。 */
    public static byte[] frameU2f(byte[] data, byte[] mac) {
        if (data == null || mac == null) {
            return null;
        }
        int len = data.length;
        if (len < 1 || len > 256 || mac.length != 8) {
            return null;
        }
        byte[] inner = new byte[len + 11];
        inner[0] = 0x00;
        inner[1] = 0x00;
        inner[2] = (byte) ((len + 8) & 0xff);
        System.arraycopy(data, 0, inner, 3, len);
        System.arraycopy(mac, 0, inner, 3 + len, 8);
        return wrapFrame(0x8074, inner, inner.length);
    }

    /** scp03MacInput(byte[16] key, byte[] data): data 长度 1..256；返回 ((len+6)&~15)+38 长度缓冲。 */
    public static byte[] scp03MacInput(byte[] key, byte[] data) {
        if (key == null || key.length != 16 || data == null) {
            return null;
        }
        int len = data.length;
        if (len < 1 || len > 256) {
            return null;
        }
        int size = len - ((len + 6) & 0x0f) + 38;
        byte[] out = new byte[size];
        System.arraycopy(key, 0, out, 0, 16);
        out[16] = (byte) 0x80;
        out[17] = 0x70;
        out[18] = (byte) 0x80;
        out[19] = 0x00;
        out[20] = 0x18;
        System.arraycopy(data, 0, out, 21, len);
        out[21 + len] = (byte) 0x80;
        return out;
    }

    /** u2fMacInput(byte[16] key, byte[] data): data 长度 1..256；返回 ((len+6)&~15)+38 长度缓冲。 */
    public static byte[] u2fMacInput(byte[] key, byte[] data) {
        if (key == null || key.length != 16 || data == null) {
            return null;
        }
        int len = data.length;
        if (len < 1 || len > 256) {
            return null;
        }
        int size = len - ((len + 6) & 0x0f) + 38;
        byte[] out = new byte[size];
        System.arraycopy(key, 0, out, 0, 16);
        out[16] = (byte) 0x80;
        out[17] = 0x74;
        out[18] = 0x00;
        out[19] = 0x00;
        out[20] = (byte) ((len + 8) & 0xff);
        System.arraycopy(data, 0, out, 21, len);
        out[21 + len] = (byte) 0x80;
        return out;
    }

    public static String hexEncode(byte[] data) {
        if (data == null) {
            return null;
        }
        char[] digits = "0123456789abcdef".toCharArray();
        char[] out = new char[data.length * 2];
        for (int i = 0; i < data.length; i++) {
            int v = data[i] & 0xff;
            out[i * 2] = digits[v >>> 4];
            out[i * 2 + 1] = digits[v & 0x0f];
        }
        return new String(out);
    }

    /** 追加 CRC16（LE）到 buf 前 len 字节（返回新数组）。 */
    public static byte[] appendCrc(byte[] buf, int off, int len) {
        if (buf == null || len <= 0 || off < 0 || off + len > buf.length) {
            return null;
        }
        int crc = Crc16.crc16(buf, off, len);
        if (crc < 0) {
            return null;
        }
        byte[] out = Arrays.copyOf(buf, off + len + 2);
        Crc16.putLe16(out, off + len, crc);
        return out;
    }

    private static void putBe32(byte[] buf, int off, int v) {
        buf[off] = (byte) ((v >>> 24) & 0xff);
        buf[off + 1] = (byte) ((v >>> 16) & 0xff);
        buf[off + 2] = (byte) ((v >>> 8) & 0xff);
        buf[off + 3] = (byte) (v & 0xff);
    }
}
