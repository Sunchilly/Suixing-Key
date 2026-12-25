package com.changan.carctrl.engine.protocol;

import java.util.Locale;

/** 字节/十六进制通用工具，统一原先分散在 BleEngine/BleGattClient/JavaCyWall/CloudKeyProvisioner 的重复实现。 */
public final class ByteUtil {
    private ByteUtil() {
    }

    /** 字节数组转小写十六进制；null 返回空串。 */
    public static String toHex(byte[] b) {
        if (b == null) return "";
        char[] digits = "0123456789abcdef".toCharArray();
        char[] out = new char[b.length * 2];
        for (int i = 0; i < b.length; i++) {
            int v = b[i] & 0xff;
            out[i * 2] = digits[v >>> 4];
            out[i * 2 + 1] = digits[v & 0x0f];
        }
        return new String(out);
    }

    /**
     * 十六进制字符串转字节数组，兼容 ':' / 空格分隔。
     * 非法或奇数长度返回 null（调用方据此判定失败）。
     */
    public static byte[] parseHex(String s) {
        if (s == null) return null;
        String t = s.replace(":", "").replace(" ", "").trim();
        if (t.isEmpty() || (t.length() & 1) != 0) return null;
        byte[] out = new byte[t.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int a = Character.digit(t.charAt(i * 2), 16);
            int b = Character.digit(t.charAt(i * 2 + 1), 16);
            if (a < 0 || b < 0) return null;
            out[i] = (byte) ((a << 4) | b);
        }
        return out;
    }

    /** 拼接；任一侧为 null 时按空数组处理，避免上层因一条空帧就抛 NPE。 */
    public static byte[] concat(byte[] a, byte[] b) {
        if (a == null && b == null) return new byte[0];
        if (a == null) return b.clone();
        if (b == null) return a.clone();
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    /** 兼容性：保留 Locale.US 格式化语义的 toHex（与旧 String.format("%02x") 输出一致）。 */
    public static String toHexLoose(byte[] b) {
        if (b == null) return "";
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format(Locale.US, "%02x", x));
        return sb.toString();
    }
}
