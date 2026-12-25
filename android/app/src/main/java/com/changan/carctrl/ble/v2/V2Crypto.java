package com.changan.carctrl.ble.v2;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * V2 蓝牙数字钥匙协议原语（离线向量校验通过）。
 *
 * 仅依赖 JDK 标准库；不含任何账号、车辆、钥匙凭据。
 * 向量来源：research/probes/v2_动态调试工具_probe_out.jsonl，校验器：research/probes/v2_algorithm_verify.py。
 */
public final class V2Crypto {
    public static final int SOF = 0x5A;
    public static final int DIRECTION_REQUEST = 16;
    public static final int DIRECTION_RESPONSE = 0;
    public static final int ENCRYPT_NO = 0;
    public static final int ENCRYPT_YSE = 8;
    public static final int RESPONSE_ASYNC = 4;
    public static final int RESPONSE_SYNC = 0;
    public static final int SUBPACKAGE_ALL = 0;
    public static final int SUBPACKAGE_START = 1;
    public static final int SUBPACKAGE_CENTER = 2;
    public static final int SUBPACKAGE_END = 3;

    private V2Crypto() {}

    /** AES-128-CBC / NoPadding，要求 key 16 字节、iv 16 字节、明文长度为 16 的倍数。 */
    public static byte[] aesEncrypt(byte[] key, byte[] iv, byte[] plain) {
        return aes(Cipher.ENCRYPT_MODE, key, iv, plain);
    }

    public static byte[] aesDecrypt(byte[] key, byte[] iv, byte[] cipherText) {
        return aes(Cipher.DECRYPT_MODE, key, iv, cipherText);
    }

    private static byte[] aes(int mode, byte[] key, byte[] iv, byte[] data) {
        if (key == null || key.length != 16) throw new IllegalArgumentException("AES-128 key must be 16 bytes");
        if (iv == null || iv.length != 16) throw new IllegalArgumentException("AES IV must be 16 bytes");
        if (data == null || data.length % 16 != 0) throw new IllegalArgumentException("AES data must be multiple of 16 bytes");
        try {
            Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
            c.init(mode, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            return c.doFinal(data);
        } catch (Exception e) {
            throw new IllegalStateException("AES CBC failed", e);
        }
    }

    /** ISO/IEC 7816-4 填充：追加 0x80，再补 0x00 至 16 字节对齐。 */
    public static byte[] iso7816Pad(byte[] data) {
        int len = ((data.length + 1 + 15) / 16) * 16;
        byte[] out = Arrays.copyOf(data, len);
        out[data.length] = (byte) 0x80;
        return out;
    }

    /** CRC16/CCITT-FALSE：poly 0x1021，init 0xFFFF，无反射，无终异或。 */
    public static int crc16CcittFalse(byte[] data) {
        int crc = 0xFFFF;
        for (byte b : data) {
            crc ^= (b & 0xFF) << 8;
            for (int i = 0; i < 8; i++) {
                crc = (crc & 0x8000) != 0 ? ((crc << 1) ^ 0x1021) & 0xFFFF : (crc << 1) & 0xFFFF;
            }
        }
        return crc & 0xFFFF;
    }

    /** 5 字节帧头：5A | BE16(bodySize + 2) | (direction|encrypt|response|subpackage) | fsn。 */
    public static byte[] createHeader(int bodySize, int direction, int encrypt,
                                      int response, int subpackage, int fsn) {
        int total = bodySize + 2;
        return new byte[] {
            (byte) SOF,
            (byte) ((total >> 8) & 0xFF), (byte) (total & 0xFF),
            (byte) (direction | encrypt | response | subpackage),
            (byte) (fsn & 0xFF)
        };
    }

    /** 校验和 = CRC16_CCITT_FALSE(header || body)，大端 2 字节。 */
    public static byte[] calculateCheckSum(byte[] header, byte[] body) {
        int crc = crc16CcittFalse(concat(header, body));
        return new byte[] { (byte) ((crc >> 8) & 0xFF), (byte) (crc & 0xFF) };
    }

    public static boolean checkCheckSum(byte[] header, byte[] body, byte[] checkSum) {
        return checkSum != null && checkSum.length == 2
                && Arrays.equals(calculateCheckSum(header, body), checkSum);
    }

    /** 完整帧：header || body || checksum；body 已按 encrypt 标志加密。 */
    public static byte[] createFrame(int direction, int encrypt, int response,
                                     int subpackage, int fsn, byte[] body) {
        byte[] header = createHeader(body.length, direction, encrypt, response, subpackage, fsn);
        return concat(header, body, calculateCheckSum(header, body));
    }

    /** TLV：1 字节长度（tag 支持十六进制串，如 "02" / "9F1E"）。 */
    public static byte[] tlv(String hexTag, byte[] value) {
        byte[] tag = hexToBytes(hexTag);
        if (value.length > 255) throw new IllegalArgumentException("TLV length > 255");
        return concat(tag, new byte[] { (byte) value.length }, value);
    }

    public static byte[] tlvResponseStatus(int status) {
        return new byte[] { 0x00, 0x01, (byte) (status & 0xFF) };
    }

    public static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) if (p != null) out.write(p, 0, p.length);
        return out.toByteArray();
    }

    public static byte[] getLast(byte[] data, int n) {
        if (data == null || data.length < n) throw new IllegalArgumentException("data shorter than " + n);
        return Arrays.copyOfRange(data, data.length - n, data.length);
    }

    public static byte[] sha256(byte[] data) {
        return digest("SHA-256", data);
    }

    public static byte[] md5(byte[] data) {
        return digest("MD5", data);
    }

    private static byte[] digest(String alg, byte[] data) {
        try {
            return MessageDigest.getInstance(alg).digest(data);
        } catch (Exception e) {
            throw new IllegalStateException(alg + " unavailable", e);
        }
    }

    public static byte[] intToHexByteArray(int value, int bytes) {
        byte[] out = new byte[bytes];
        for (int i = bytes - 1; i >= 0; i--) {
            out[i] = (byte) (value & 0xFF);
            value >>>= 8;
        }
        return out;
    }

    public static byte[] hexToBytes(String hex) {
        if (hex == null || (hex.length() & 1) != 0) throw new IllegalArgumentException("bad hex");
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    public static String bytesToHex(byte[] data, boolean upper) {
        String digits = upper ? "0123456789ABCDEF" : "0123456789abcdef";
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            int v = b & 0xFF;
            sb.append(digits.charAt(v >>> 4)).append(digits.charAt(v & 0x0F));
        }
        return sb.toString();
    }

    public static int hexToInt(byte[] data) {
        int v = 0;
        for (byte b : data) v = (v << 8) | (b & 0xFF);
        return v;
    }

    /** 自检：以 R1 基准向量逐项核对，全部通过返回 true。 */
    public static boolean selfTest() {
        byte[] k = hexToBytes("000102030405060708090a0b0c0d0e0f");
        byte[] iv1 = hexToBytes("101112131415161718191a1b1c1d1e1f");
        byte[] iv2 = hexToBytes("202122232425262728292a2b2c2d2e2f");
        byte[] p16 = "ABCDEFGHIJKLMNOP".getBytes(StandardCharsets.US_ASCII);
        byte[] p32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZABCDEF".getBytes(StandardCharsets.US_ASCII);

        check("AES p16/iv1", "8ea07eb4477cd88cf75583500cf45999", bytesToHex(aesEncrypt(k, iv1, p16), false));
        check("AES p16/iv2", "222449f832045b41dbb7457845ee283b", bytesToHex(aesEncrypt(k, iv2, p16), false));
        check("AES p32/iv1", "8ea07eb4477cd88cf75583500cf459999a1a4afe205d230baed6ae37c2830ccc",
                bytesToHex(aesEncrypt(k, iv1, p32), false));
        check("AES dec", "4142434445464748494a4b4c4d4e4f50",
                bytesToHex(aesDecrypt(k, iv1, hexToBytes("8ea07eb4477cd88cf75583500cf45999")), false));

        check("CRC16 empty", "ffff", String.format("%04x", crc16CcittFalse(new byte[0])));
        check("CRC16 00", "e1f0", String.format("%04x", crc16CcittFalse(hexToBytes("00"))));
        check("CRC16 sample", "10c9", String.format("%04x",
                crc16CcittFalse(hexToBytes("5a0c1800006109010400000001020401050000"))));

        check("CheckSum body", "10c9", bytesToHex(
                calculateCheckSum(hexToBytes("5a0c180000"), hexToBytes("6109010400000001020401050000")), false));
        check("CheckSum empty", "e760", bytesToHex(
                calculateCheckSum(hexToBytes("5a0c180000"), new byte[0]), false));

        check("Header 12/16/8", "5a000e1800", bytesToHex(createHeader(12, 16, 8, 0, 0, 0), false));
        check("Header 20/16/8/4/1/2", "5a00161d02", bytesToHex(createHeader(20, 16, 8, 4, 1, 2), false));
        check("Header 255/16/8/0/3/0", "5a01011b00", bytesToHex(createHeader(255, 16, 8, 0, 3, 0), false));

        check("ISO7816 len0", "80000000000000000000000000000000", bytesToHex(iso7816Pad(new byte[0]), false));
        check("ISO7816 len15", "4142434445464748494a4b4c4d4e4f80", bytesToHex(iso7816Pad(
                "ABCDEFGHIJKLMNO".getBytes(StandardCharsets.US_ASCII)), false));
        check("ISO7816 len16", "4142434445464748494a4b4c4d4e4f5080000000000000000000000000000000",
                bytesToHex(iso7816Pad(p16), false));

        check("TLV 02/01050000", "020401050000", bytesToHex(tlv("02", hexToBytes("01050000")), false));
        check("TLV status 8", "000108", bytesToHex(tlvResponseStatus(8), false));
        check("concat", "0102030405", bytesToHex(concat(hexToBytes("0102"), hexToBytes("0304"), hexToBytes("05")), false));
        check("md5", "900150983cd24fb0d6963f7d28e17f72", bytesToHex(md5("abc".getBytes(StandardCharsets.US_ASCII)), false));
        check("sha256", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                bytesToHex(sha256("abc".getBytes(StandardCharsets.US_ASCII)), false));
        check("intToHex4 startEngine", "01050100", bytesToHex(intToHexByteArray(17105152, 4), false));
        check("intToHex4 stopEngine", "01050200", bytesToHex(intToHexByteArray(17105408, 4), false));
        check("hexToInt", "01050000", String.format("%08x", hexToInt(hexToBytes("01050000"))));
        return true;
    }

    private static void check(String name, String expect, String actual) {
        if (!expect.equals(actual)) throw new AssertionError(name + " expect=" + expect + " actual=" + actual);
    }

    public static void main(String[] args) {
        System.out.println("V2Crypto selfTest = " + selfTest());
    }
}
