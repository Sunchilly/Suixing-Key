package com.changan.carctrl.ble.v2;

import org.json.JSONObject;

/**
 * V2（ICCOA）蓝牙钥匙材料。由云端 download 返回、用本机 RSA 私钥解密后得到。
 *
 * 字段含义（BleInfo / CardInfo）：
 *  - cardSeid : 手机 SE 标识（= 本机 deviceId 的 16 进制串，GPD 里以 TLV 5A 上送）
 *  - cardId   : 车端钥匙卡 ID（GPD 里以 TLV 9F3B 上送）
 *  - cardInfo : 车端校验用的卡片信息密文（GPD 里以 TLV 9F05 上送）
 *  - dKey     : 16 字节分散密钥，用于派生会话密钥
 *  - bleMac   : 车机蓝牙 MAC（云端下发，可空；空时用已记住的车辆 MAC）
 */
public final class V2KeyMaterial {
    public String cardSeid;      // hex, 32 chars
    public String cardId;        // hex
    public String cardInfo;      // hex
    public String dKey;          // hex, 32 chars
    public String bleMac;
    public String keyId;
    public String carId;
    public int protocolType = 3;
    public int cardAtc;          // 持久化的 ATC 计数
    public long updatedAt;

    public boolean isComplete() {
        return notEmpty(cardSeid) && notEmpty(cardId) && notEmpty(cardInfo) && notEmpty(dKey);
    }

    public byte[] cardSeidBytes() { return V2Crypto.hexToBytes(cardSeid); }
    public byte[] cardIdBytes()   { return V2Crypto.hexToBytes(cardId); }
    public byte[] cardInfoBytes() { return V2Crypto.hexToBytes(cardInfo); }
    public byte[] dKeyBytes()     { return V2Crypto.hexToBytes(dKey); }

    public String toJson() {
        try {
            JSONObject o = new JSONObject();
            o.put("cardSeid", cardSeid);
            o.put("cardId", cardId);
            o.put("cardInfo", cardInfo);
            o.put("dKey", dKey);
            o.put("bleMac", bleMac == null ? "" : bleMac);
            o.put("keyId", keyId == null ? "" : keyId);
            o.put("carId", carId == null ? "" : carId);
            o.put("protocolType", protocolType);
            o.put("cardAtc", cardAtc);
            o.put("updatedAt", updatedAt);
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    public static V2KeyMaterial fromJson(String raw) {
        try {
            JSONObject o = new JSONObject(raw);
            V2KeyMaterial m = new V2KeyMaterial();
            m.cardSeid = o.optString("cardSeid", "");
            m.cardId = o.optString("cardId", "");
            m.cardInfo = o.optString("cardInfo", "");
            m.dKey = o.optString("dKey", "");
            m.bleMac = o.optString("bleMac", "");
            m.keyId = o.optString("keyId", "");
            m.carId = o.optString("carId", "");
            m.protocolType = o.optInt("protocolType", 3);
            m.cardAtc = o.optInt("cardAtc", 0);
            m.updatedAt = o.optLong("updatedAt", 0L);
            return m;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean notEmpty(String s) { return s != null && !s.isEmpty(); }
}
