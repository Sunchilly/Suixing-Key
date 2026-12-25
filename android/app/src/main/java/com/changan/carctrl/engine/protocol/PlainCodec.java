package com.changan.carctrl.engine.protocol;

/**
 * 控制/心跳/明文指令编码（逐函数对应 libdkcore.so 的 DkCore 原生实现）。
 * 这些函数不经过 wrapFrame，返回纯明文负载。
 */
public final class PlainCodec {
    // .rodata @0x175c：opCode 表（7 项）
    private static final int[] OPCODE_TABLE = {
            0xA1000001, 0xA1000000, 0xA2000003, 0xA2000002, 0xB2000002, 0xA3000001, 0xA3000000
    };
    private static final byte[] PLAIN48_PREFIX = {0x02, 0x2e, 0x03, 0x08};
    private static final byte[] PLAIN48_INDEX0 = {
            0x01, 0x50, 0x50, 0x01, 0x01, 0x00, 0x32, (byte) 0xf0, 0x04, 0x20
    };

    private PlainCodec() {
    }

    /** tdpMode(): 原生固定返回 2。 */
    public static int tdpMode() {
        return 2;
    }

    /** opCode(index): 与 DkCore.opCode 比对通过的 7 项操作码表，越界返回 0。 */
    public static int opCode(int index) {
        if (index < 0 || index >= OPCODE_TABLE.length) {
            return 0;
        }
        return OPCODE_TABLE[index];
    }

    /** plainOperate(int a, int b): 16 字节 = 86 04 | BE32(a) | 87 04 | BE32(b) | 80 00 00 00。 */
    public static byte[] plainOperate(int a, int b) {
        byte[] out = new byte[16];
        out[0] = (byte) 0x86;
        out[1] = 0x04;
        putBe32(out, 2, a);
        out[6] = (byte) 0x87;
        out[7] = 0x04;
        putBe32(out, 8, b);
        out[12] = (byte) 0x80;
        out[13] = 0x00;
        out[14] = 0x00;
        out[15] = 0x00;
        return out;
    }

    /** plain48(int index, byte[32] data): 48 字节；index 0..6，data 长度必须 32。 */
    public static byte[] plain48(int index, byte[] data) {
        if (data == null || data.length != 32 || index < 0 || index > 6) {
            return null;
        }
        byte[] out = new byte[48];
        System.arraycopy(PLAIN48_PREFIX, 0, out, 0, 4);
        if (index == 0) {
            System.arraycopy(PLAIN48_INDEX0, 0, out, 4, 10);
        } else {
            putBe32(out, 4, OPCODE_TABLE[index]);
            out[8] = 0x00;
            out[9] = 0x00;
            out[10] = 0x00;
            out[11] = 0x00;
            out[12] = 0x04;
            out[13] = 0x20;
        }
        System.arraycopy(data, 0, out, 14, 32);
        out[46] = 0x00;
        out[47] = 0x00;
        return out;
    }

    /** plain48Raw(byte[32] data, byte[8] mac): 48 字节 = 02 2e 03 08 | mac | 04 20 | data | 00 00。 */
    public static byte[] plain48Raw(byte[] data, byte[] mac) {
        if (data == null || mac == null || data.length != 32 || mac.length != 8) {
            return null;
        }
        byte[] out = new byte[48];
        System.arraycopy(PLAIN48_PREFIX, 0, out, 0, 4);
        System.arraycopy(mac, 0, out, 4, 8);
        out[12] = 0x04;
        out[13] = 0x20;
        System.arraycopy(data, 0, out, 14, 32);
        out[46] = 0x00;
        out[47] = 0x00;
        return out;
    }

    /**
     * heartbeat16(int a, int b, int c): 16 字节 =
     * 01 0e | BE64(当前毫秒时间戳) | 01 01 | a | b | c | 00。
     */
    public static byte[] heartbeat16(int a, int b, int c) {
        return heartbeat16(a, b, c, System.currentTimeMillis());
    }

    public static byte[] heartbeat16(int a, int b, int c, long nowMs) {
        byte[] out = new byte[16];
        out[0] = 0x01;
        out[1] = 0x0e;
        putBe64(out, 2, nowMs);
        out[10] = 0x01;
        out[11] = 0x01;
        out[12] = (byte) (a & 0xff);
        out[13] = (byte) (b & 0xff);
        out[14] = (byte) (c & 0xff);
        out[15] = 0x00;
        return out;
    }

    /** mcuActivate16(): 16 字节 = 05 0e | BE64(当前毫秒时间戳) | 'a' 'b' 'c' 'i' | 00 00。 */
    public static byte[] mcuActivate16() {
        return mcuActivate16(System.currentTimeMillis());
    }

    public static byte[] mcuActivate16(long nowMs) {
        byte[] out = new byte[16];
        out[0] = 0x05;
        out[1] = 0x0e;
        putBe64(out, 2, nowMs);
        out[10] = 0x61;
        out[11] = 0x62;
        out[12] = 0x63;
        out[13] = 0x69;
        out[14] = 0x00;
        out[15] = 0x00;
        return out;
    }

    /** controlIv(int v): 16 字节 = 12 个 0 + BE32(v)。 */
    public static byte[] controlIv(int v) {
        byte[] out = new byte[16];
        putBe32(out, 12, v);
        return out;
    }

    /** u2fTriggerTlv(byte[] data): data 长度 1..64；输出 0x93 | len | data。 */
    public static byte[] u2fTriggerTlv(byte[] data) {
        if (data == null) {
            return null;
        }
        int len = data.length;
        if (len < 1 || len > 64) {
            return null;
        }
        byte[] out = new byte[len + 2];
        out[0] = (byte) 0x93;
        out[1] = (byte) (len & 0xff);
        System.arraycopy(data, 0, out, 2, len);
        return out;
    }

    /** extractSga(byte[] data): 查找首个 85 08 TLV，返回其后 8 字节；找不到/长度<10 返回 null。 */
    public static byte[] extractSga(byte[] data) {
        if (data == null || data.length < 10) {
            return null;
        }
        for (int i = 0; i + 10 <= data.length; i++) {
            if ((data[i] & 0xff) == 0x85 && (data[i + 1] & 0xff) == 0x08) {
                byte[] out = new byte[8];
                System.arraycopy(data, i + 2, out, 0, 8);
                return out;
            }
        }
        return null;
    }

    /**
     * pad(byte[] data): ISO9797-1 method 2 风格填充（含 0x80 与 0x00）。
     * data 长度 1..4096；总长 = len - ((len + 1) & 0xf) + 17。
     */
    public static byte[] pad(byte[] data) {
        if (data == null) {
            return null;
        }
        int len = data.length;
        if (len < 1 || len > 4096) {
            return null;
        }
        int total = len - ((len + 1) & 0x0f) + 17;
        byte[] out = new byte[total];
        System.arraycopy(data, 0, out, 0, len);
        out[len] = (byte) 0x80;
        return out;
    }

    /** buildEngine(byte[] a, byte[] b): 两数组长度均 >=16；输出 10 + a[0..15] + 10 + b[0..15]。 */
    public static byte[] buildEngine(byte[] a, byte[] b) {
        if (a == null || b == null || a.length < 16 || b.length < 16) {
            return null;
        }
        byte[] out = new byte[34];
        out[0] = 0x10;
        System.arraycopy(a, 0, out, 1, 16);
        out[17] = 0x10;
        System.arraycopy(b, 0, out, 18, 16);
        return out;
    }

    private static void putBe32(byte[] buf, int off, int v) {
        buf[off] = (byte) ((v >>> 24) & 0xff);
        buf[off + 1] = (byte) ((v >>> 16) & 0xff);
        buf[off + 2] = (byte) ((v >>> 8) & 0xff);
        buf[off + 3] = (byte) (v & 0xff);
    }

    private static void putBe64(byte[] buf, int off, long v) {
        for (int i = 7; i >= 0; i--) {
            buf[off + i] = (byte) (v & 0xff);
            v >>>= 8;
        }
    }
}
