package com.changan.carctrl.ble.v2;

import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Cipher;

/**
 * V2 蓝牙数字钥匙协议层（GPD/AUTH 认证、RKE 点火/熄火帧、云端签名信封）。
 *
 * 算法原语与常量来自公开向量集；所有密码学原语由 V2Crypto 提供。
 * 本类不内置任何账号、车辆、钥匙材料；密钥与会话参数由调用方在运行时注入。
 */
public final class V2Protocol {
    public static final int RKE_START_ENGINE = 17105152; // 0x01050100
    public static final int RKE_STOP_ENGINE = 17105408;  // 0x01050200
    public static final int COMMAND_ID_AUTH = 1;
    public static final int MESSAGE_ID_COMMAND = 2;
    public static final int COMMAND_ID_COMMAND_RKE_CONTROL = 3;
    public static final int AUTH_TYPE_LAUNCH_FLAG = 8;
    public static final String AUTH_TYPE_LAUNCH = "LAUNCH";
    public static final String STATUS_SUCCESS = "9000";
    private static final SecureRandom RNG = new SecureRandom();

    private V2Protocol() {}

    /** GPD 派生会话密钥：取 AES-128-CBC 密文末 16 字节。IV = readerKeyParameter。 */
    public static byte[] deriveSessionKey(byte[] dKey, byte[] readerKeyParameter,
                                          byte[] readerRnd, byte[] cardRnd) {
        byte[] sessionData = V2Crypto.iso7816Pad(V2Crypto.concat(readerRnd, cardRnd, readerKeyParameter));
        return V2Crypto.getLast(V2Crypto.aesEncrypt(dKey, readerKeyParameter, sessionData), 16);
    }

    public static byte[] sessionKeyIv(byte[] readerRnd, byte[] cardRnd) {
        return V2Crypto.concat(readerRnd, cardRnd);
    }

    /** GPD 响应：77(5A/9F3B/9F3E/9F05/73) + 9000。 */
    public static byte[] buildGpdResponse(byte[] cardSeid, byte[] cardId, byte[] cardRnd,
                                          byte[] cardInfo, byte[] cardAtc, byte[] readerRnd,
                                          byte[] sessionKey, byte[] sessionKeyIv) {
        byte[] complexGpd = V2Crypto.iso7816Pad(V2Crypto.concat(
                V2Crypto.tlv("9F36", cardAtc), V2Crypto.tlv("9F37", readerRnd)));
        byte[] cardAuthRes = V2Crypto.aesEncrypt(sessionKey, sessionKeyIv, complexGpd);
        byte[] template = V2Crypto.tlv("77", V2Crypto.concat(
                V2Crypto.tlv("5A", cardSeid),
                V2Crypto.tlv("9F3B", cardId),
                V2Crypto.tlv("9F3E", cardRnd),
                V2Crypto.tlv("9F05", cardInfo),
                V2Crypto.tlv("73", cardAuthRes)));
        return V2Crypto.concat(template, V2Crypto.hexToBytes(STATUS_SUCCESS));
    }

    /** AUTH 响应：77(AES(sessionKey, sessionKeyIv, ISO7816Pad(sha256(9F37(readerRnd))))) + 9000。 */
    public static byte[] buildAuthResponse(byte[] readerRnd, byte[] sessionKey, byte[] sessionKeyIv) {
        byte[] digest = V2Crypto.sha256(V2Crypto.tlv("9F37", readerRnd));
        byte[] enc = V2Crypto.aesEncrypt(sessionKey, sessionKeyIv, V2Crypto.iso7816Pad(digest));
        return V2Crypto.concat(V2Crypto.tlv("77", enc), V2Crypto.hexToBytes(STATUS_SUCCESS));
    }

    /** RKE 控车明文体：61 | 01 04 BE32(counter) | 02 04 BE32(command)。 */
    public static byte[] buildRkeBody(int counter, int command) {
        return V2Crypto.tlv("61", V2Crypto.concat(
                V2Crypto.tlv("01", V2Crypto.intToHexByteArray(counter, 4)),
                V2Crypto.tlv("02", V2Crypto.intToHexByteArray(command, 4))));
    }

    /** 将 RKE 指令封装为 V2 蓝牙帧（direction=16, encrypt=8, subpackage=0, fsn=0）。 */
    public static byte[] buildRkeFrame(int counter, int command,
                                       byte[] sessionKey, byte[] sessionKeyIv) {
        byte[] plain = buildRkeBody(counter, command);
        byte[] encrypted = V2Crypto.aesEncrypt(sessionKey, sessionKeyIv, V2Crypto.iso7816Pad(plain));
        return V2Crypto.createFrame(V2Crypto.DIRECTION_REQUEST, V2Crypto.ENCRYPT_YSE,
                V2Crypto.RESPONSE_SYNC, V2Crypto.SUBPACKAGE_ALL, 0, encrypted);
    }

    /** 云端签名信封：addSign 的签名内容为按 TreeMap 键序拼接的全部值（不含 nonce 之前的 sign）的 SHA-256。 */
    public static String signDigestHex(TreeMap<String, Object> params) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Object> e : params.entrySet()) {
            sb.append(String.valueOf(e.getValue()));
        }
        return V2Crypto.bytesToHex(V2Crypto.sha256(sb.toString().getBytes(StandardCharsets.UTF_8)), false);
    }

    public static String createNonce() {
        byte[] raw = new byte[8];
        RNG.nextBytes(raw);
        return V2Crypto.bytesToHex(raw, true);
    }

    /** privateKeySign = NONEwithRSA(sha256(按 TreeMap 键序拼接的值))；base64 输出。 */
    public static String privateKeySign(TreeMap<String, Object> params, PrivateKey localPrivateKey) throws Exception {
        Signature_NONEwithRSA signer = new Signature_NONEwithRSA(localPrivateKey);
        return Base64.getEncoder().encodeToString(signer.sign(V2Crypto.hexToBytes(signDigestHex(params))));
    }

    /** encode：Gson 风格 JSON（HTML 转义）按 245 字节分块，逐块 RSA/None/PKCS1Padding 加密后 base64。 */
    public static String encodeEnvelope(TreeMap<String, Object> signedParams, PublicKey serverPublicKey) throws Exception {
        byte[] json = gsonLikeJson(signedParams).getBytes(StandardCharsets.UTF_8);
        Cipher rsa;
        try {
            rsa = Cipher.getInstance("RSA/None/PKCS1Padding"); // Android Conscrypt
        } catch (java.security.NoSuchAlgorithmException e) {
            rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding");  // 标准 JDK 等价实现
        }
        rsa.init(Cipher.ENCRYPT_MODE, serverPublicKey);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (int off = 0; off < json.length; off += 245) {
            int len = Math.min(245, json.length - off);
            out.write(rsa.doFinal(json, off, len));
        }
        return Base64.getEncoder().encodeToString(out.toByteArray());
    }

    /** 生成 HTML 转义的紧凑 JSON，字段顺序与 TreeMap 一致（与 Gson 默认行为一致）。 */
    public static String gsonLikeJson(TreeMap<String, Object> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(escapeJson(e.getKey())).append("\":\"");
            sb.append(escapeJson(String.valueOf(e.getValue()))).append('"');
        }
        return sb.append('}').toString();
    }

    private static String escapeJson(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '=': sb.append("\\u003d"); break;
                case '<': sb.append("\\u003c"); break;
                case '>': sb.append("\\u003e"); break;
                case '&': sb.append("\\u0026"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }

    /** NONEwithRSA：SHA-256 摘要已由调用方计算，直接做 PKCS#1 v1.5 私钥运算。 */
    private static final class Signature_NONEwithRSA {
        private final PrivateKey key;
        Signature_NONEwithRSA(PrivateKey key) { this.key = key; }
        byte[] sign(byte[] digest32) throws Exception {
            if (digest32.length != 32) throw new IllegalArgumentException("NONEwithRSA needs 32-byte digest");
            Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            c.init(Cipher.ENCRYPT_MODE, key);
            return c.doFinal(digest32);
        }
    }
}
