package com.changan.carctrl;

import android.content.Context;
import android.content.SharedPreferences;

import com.changan.carctrl.ble.BleScanner;
import com.changan.carctrl.ble.v2.V2KeyMaterial;
import com.changan.carctrl.ble.v2.V2KeyProvisioner;
import com.changan.carctrl.ble.v2.V2PresenceService;

import org.json.JSONObject;

/** V2（车内启动）蓝牙钥匙的前端桥接。 */
public final class V2Bridge {
    private V2Bridge() {}

    public static JSONObject status(Context c) {
        JSONObject o = new JSONObject();
        try {
            V2KeyMaterial m = V2KeyProvisioner.material(c);
            SharedPreferences sp = c.getSharedPreferences("v2key", Context.MODE_PRIVATE);
            o.put("hasKey", m != null && m.isComplete());
            if (m != null) {
                o.put("cardId", m.cardId);
                o.put("cardSeid", m.cardSeid);
                o.put("keyId", m.keyId);
                o.put("bleMac", m.bleMac == null ? "" : m.bleMac);
                o.put("updatedAt", m.updatedAt);
                o.put("protocolType", m.protocolType);
            }
            o.put("publicKeyId", sp.getString("publicKeyId", ""));
            o.put("presence", V2PresenceService.enabled(c));
            o.put("linkState", V2PresenceService.state(c));
            o.put("linkDetail", V2PresenceService.detail(c));
            o.put("knownMac", BleScanner.knownMac(c));
            o.put("userId", mask(c.getSharedPreferences("carctrl", Context.MODE_PRIVATE)
                    .getString("userId", "")));
        } catch (Exception e) {
            try { o.put("error", e.toString()); } catch (Exception ignored) { SxLog.quiet("V2Bridge", ignored); }
        }
        return o;
    }

    public static JSONObject provision(Context c) {
        return new V2KeyProvisioner(c).provision();
    }

    public static JSONObject presence(Context c, boolean enable) {
        JSONObject o = new JSONObject();
        try {
            if (enable) {
                V2KeyMaterial m = V2KeyProvisioner.material(c);
                if (m == null || !m.isComplete()) throw new IllegalStateException("请先下载 V2 车钥匙");
                V2PresenceService.start(c);
            } else {
                V2PresenceService.stop(c);
            }
            o.put("ok", true);
            o.put("presence", enable);
        } catch (Exception e) {
            try { o.put("ok", false).put("error", e.getMessage()); } catch (Exception ignored) { SxLog.quiet("V2Bridge", ignored); }
        }
        return o;
    }

    public static JSONObject clear(Context c) {
        new V2KeyProvisioner(c).clear();
        V2PresenceService.stop(c);
        return new JSONObject();
    }

    private static String mask(String s) {
        if (s == null || s.length() <= 4) return "";
        return s.substring(0, 2) + "****" + s.substring(s.length() - 2);
    }
}
