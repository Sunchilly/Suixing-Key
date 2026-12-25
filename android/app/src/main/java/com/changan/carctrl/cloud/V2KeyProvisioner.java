package com.changan.carctrl.ble.v2;

import com.changan.carctrl.SxLog;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;

import javax.crypto.Cipher;

/**
 * V2 车钥匙云端下发（/app2/api/dk 系列）。
 *
 * 流程：
 *   1. 本机生成/复用 RSA-2048 密钥对（PKCS8 + X509）
 *   2. GET  /app2/api/v2/security/key        取服务端 RSA 公钥
 *   3. POST /app2/api/dk/key/register        登记本机公钥，拿 publicKeyId
 *   4. POST /app2/api/dk/key/query-key       查该车可用钥匙（找车主钥匙）
 *   5. POST /app2/api/dk/key/download        下载车主钥匙（服务端用本机公钥加密）
 *   6. 本机私钥解密 cardInfoEnc / dkeyEnc → V2KeyMaterial
 *
 * 所有请求：token + s=encode(addSign(params))。
 */
public final class V2KeyProvisioner {
    private static final String TAG = "V2Key";
    public static final String HOST = "https://m.iov.changan.com.cn";
    public static final String APP_ID = "com.changan." + "uni"; // 车厂服务端白名单内的应用标识
    private static final String PREF = "v2key";
    private static final String PREF_CAR = "carctrl";

    private final Context ctx;
    private final SharedPreferences sp;

    public V2KeyProvisioner(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.sp = this.ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    // ---------------------------------------------------------------- public

    /** 一步到位：注册公钥 → 查钥匙 → 下载 → 解密 → 落库。返回诊断 JSON。 */
    public JSONObject provision() {
        JSONObject out = new JSONObject();
        try {
            String token = carPrefs().getString("token", "");
            String carId = carPrefs().getString("carId", "");
            String vin = carPrefs().getString("vin", "");
            if (token.isEmpty()) throw new IllegalStateException("未登录，请先登录长安账号");
            if (carId.isEmpty()) throw new IllegalStateException("未获取到 carId");

            String userId = resolveUserId(token);
            out.put("userId", mask(userId));
            // userId 拿不到时不再直接中断：先按“不带 userId”提交，把服务端的真实报错（缺哪个参数）暴露出来
            if (userId.isEmpty()) SxLog.w(TAG, "userId 未取到，按不带 userId 继续试探服务端");

            KeyPair kp = keyPair();
            String publicB64 = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());

            String serverKeyB64 = getServerPublicKey(token);
            PublicKey serverKey = parsePublicKey(serverKeyB64);
            out.put("securityKey", "ok");

            // 账号档案里通常带 userId（GET，且必须带 carId）
            if (userId.isEmpty()) {
                try {
                    JSONObject prof = http("GET", HOST + "/app2/api/user-profile/get-profile?carId="
                            + URLEncoder.encode(carId, "UTF-8") + "&token=" + URLEncoder.encode(token, "UTF-8"), null);
                    SxLog.d(TAG, "profile resp=" + trunc(prof.toString()));
                    userId = deepFindUserId(prof);
                    if (!userId.isEmpty()) {
                        carPrefs().edit().putString("userId", userId).apply();
                        out.put("userId", mask(userId));
                        SxLog.i(TAG, "userId resolved from profile");
                    }
                } catch (Throwable t) {
                    SxLog.w(TAG, "profile query failed", t);
                }
            }
            // 车辆列表兜底：POST 版本（GET 不被支持）
            if (userId.isEmpty()) {
                try {
                    JSONObject cars2 = http("POST", HOST + "/app2/api/user/cars?type=0&token="
                            + URLEncoder.encode(token, "UTF-8"), "");
                    SxLog.i(TAG, "cars(POST) keys=" + keySet(cars2));
                    userId = deepFindUserId(cars2);
                } catch (Throwable t) {
                    SxLog.w(TAG, "cars POST query failed", t);
                }
            }
            if (userId.isEmpty()) SxLog.w(TAG, "userId 仍为空：query-key 会返回空列表");

            // 云端支持哪些钥匙能力（是否允许点火 LAUNCH / ENGINE）：走加密信封（服务端要求 s 非空）
            try {
                TreeMap<String, Object> ff = params("carId", carId, "deviceInfo", deviceInfoJson());
                if (!userId.isEmpty()) ff.put("userId", userId);
                JSONObject feat = post("/app2/api/dk/key/query-supported-featured", token, serverKey, ff);
                SxLog.d(TAG, "supported-featured resp=" + trunc(feat.toString()));
            } catch (Throwable t) {
                SxLog.w(TAG, "supported-featured failed", t);
            }

            // 云端会话 ID（签发/激活钥匙前一般要先申请）
            try {
                TreeMap<String, Object> sf = params("appId", APP_ID, "carId", carId,
                        "keyType", String.valueOf(1 << 2), "deviceId", deviceId(), "phoneType", phoneType());
                if (!userId.isEmpty()) sf.put("userId", userId);
                JSONObject sess = post("/app2/api/dk/session/apply-for-session-id", token, serverKey, sf);
                SxLog.d(TAG, "session resp=" + trunc(sess.toString()));
            } catch (Throwable t) {
                SxLog.w(TAG, "session failed", t);
            }

            String publicKeyId = sp.getString("publicKeyId", "");
            if (publicKeyId.isEmpty()) {
                TreeMap<String, Object> rf = params(
                        "appId", APP_ID,
                        "publicKey", publicB64,
                        "algorithm", "RSA",
                        "deviceId", deviceId());
                if (!userId.isEmpty()) rf.put("userId", userId);
                JSONObject reg = post("/app2/api/dk/key/register", token, serverKey, rf);
                SxLog.d(TAG, "register resp=" + trunc(reg.toString()));
                // 云端把 publicKeyId 直接放在 data 里（标量字符串），不是对象
                Object rd = reg.opt("data");
                if (rd instanceof JSONObject) {
                    publicKeyId = firstNonEmpty((JSONObject) rd, "publicKeyId", "id", "keyId");
                } else if (rd instanceof String || rd instanceof Number) {
                    String s = String.valueOf(rd).trim();
                    if (!s.isEmpty() && !"null".equals(s)) publicKeyId = s;
                }
                if (publicKeyId.isEmpty()) publicKeyId = firstNonEmpty(reg, "publicKeyId", "keyId");
                if (publicKeyId.isEmpty()) throw new IllegalStateException("注册公钥未返回 publicKeyId: " + reg);
                SxLog.i(TAG, "publicKeyId=" + publicKeyId);
                sp.edit().putString("publicKeyId", publicKeyId).apply();
            }
            out.put("publicKeyId", publicKeyId);

            TreeMap<String, Object> qf = params(
                    "appId", APP_ID,
                    "carId", carId,
                    "deviceId", deviceId());
            if (!userId.isEmpty()) qf.put("userId", userId);
            SxLog.i(TAG, "query-key params keys=" + qf.keySet() + " userIdLen=" + userId.length());
            JSONObject query = post("/app2/api/dk/key/query-key", token, serverKey, qf);
            SxLog.d(TAG, "query-key resp=" + trunc(query.toString()));
            if (!ok(query)) throw new IllegalStateException("查询钥匙失败: " + query);

            JSONArray keys = asArray(query);
            if (keys == null || keys.length() == 0) {
                // 本地没有密钥记录时，先让云端把该账号名下的钥匙同步下来再查一次
                try {
                    TreeMap<String, Object> syf = params("appId", APP_ID, "carId", carId);
                    if (!userId.isEmpty()) syf.put("userId", userId);
                    JSONObject sync = post("/app2/api/dk/key/sync-key", token, serverKey, syf);
                    SxLog.d(TAG, "sync-key resp=" + trunc(sync.toString()));
                    query = post("/app2/api/dk/key/query-key", token, serverKey, qf);
                    SxLog.d(TAG, "query-key(after sync) resp=" + trunc(query.toString()));
                    keys = asArray(query);
                } catch (Throwable t) {
                    SxLog.w(TAG, "sync-key failed", t);
                }
            }
            out.put("keyCount", keys == null ? 0 : keys.length());
            JSONObject picked = pickOwnerKey(keys);
            if (picked == null) throw new IllegalStateException("云端没有可用车主钥匙（请先在车厂 App 签发蓝牙钥匙）");
            out.put("picked", picked);

            int protocolType = picked.optInt("protocolType", 3);
            String recordId = picked.optString("recordId", "");
            boolean owner = picked.optInt("cardType", 0) == 0 || recordId.isEmpty();
            JSONObject dl;
            if (owner) {
                TreeMap<String, Object> df = params(
                        "carId", carId,
                        "publicKeyId", publicKeyId,
                        "protocolType", String.valueOf(protocolType));
                if (!userId.isEmpty()) df.put("userId", userId);
                dl = post("/app2/api/dk/key/download", token, serverKey, df);
            } else {
                TreeMap<String, Object> df = params(
                        "carId", carId,
                        "publicKeyId", publicKeyId,
                        "recordId", recordId,
                        "protocolType", String.valueOf(protocolType));
                if (!userId.isEmpty()) df.put("userId", userId);
                dl = post("/app2/api/dk/key/download-share", token, serverKey, df);
            }
            if (!ok(dl)) throw new IllegalStateException("下载钥匙失败: " + dl);
            SxLog.i(TAG, "download resp keys=" + keySet(dl) + " dataKeys=" + keySet(dataOf(dl)));
            JSONObject d = dataOf(dl);
            out.put("download", summarize(d));

            String cardInfoEnc = firstNonEmpty(d, "cardInfoEnc", "cardInfo");
            String dkeyEnc = firstNonEmpty(d, "dkeyEnc", "dKeyEnc", "dKey");
            if (cardInfoEnc.isEmpty() || dkeyEnc.isEmpty()) throw new IllegalStateException("下载数据缺少 cardInfoEnc/dkeyEnc");

            byte[] cardPlain = rsaDecrypt(kp.getPrivate(), cardInfoEnc);
            byte[] dkeyPlain = rsaDecrypt(kp.getPrivate(), dkeyEnc);

            V2KeyMaterial m = new V2KeyMaterial();
            m.cardSeid = deviceId();
            String[] card = pickCard(picked, cardPlain);
            m.cardId = card[0];
            m.cardInfo = card[1];
            m.dKey = pickDKey(dkeyPlain);
            m.bleMac = firstNonEmpty(d, "bleMac", "mac");
            m.keyId = firstNonEmpty(d, "keyId");
            if (m.keyId.isEmpty()) m.keyId = picked.optString("keyId", "");
            m.carId = carId;
            m.protocolType = protocolType;
            m.updatedAt = System.currentTimeMillis();
            m.cardAtc = sp.getInt("cardAtc", 0);
            if (!m.isComplete()) {
                throw new IllegalStateException("钥匙材料解析不完整: cardId=" + m.cardId
                        + " cardInfo=" + (m.cardInfo == null ? 0 : m.cardInfo.length())
                        + " dKey=" + m.dKey);
            }
            save(m);
            if (!vin.isEmpty()) sp.edit().putString("vin", vin).apply();
            out.put("ok", true);
            out.put("key", summarizeKey(m));
            SxLog.i(TAG, "provision ok keyId=" + m.keyId + " cardId=" + m.cardId);
        } catch (Throwable t) {
            SxLog.e(TAG, "provision failed", t);
            try {
                out.put("ok", false);
                out.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
            } catch (Exception ignored) { SxLog.quiet("V2KeyProvisioner", ignored); }
        }
        return out;
    }

    public void clear() {
        sp.edit().clear().apply();
    }

    private void save(V2KeyMaterial m) {
        saveMaterial(ctx, m);
        sp.edit().putInt("cardAtc", m.cardAtc).apply();
    }

    public static V2KeyMaterial material(Context ctx) {
        String raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("material", "");
        return raw.isEmpty() ? null : V2KeyMaterial.fromJson(raw);
    }

    public static void saveMaterial(Context ctx, V2KeyMaterial m) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putString("material", m.toJson()).apply();
    }

    public static void bumpAtc(Context ctx, int atc) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putInt("cardAtc", atc).apply();
    }

    public static int atc(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt("cardAtc", 0);
    }

    // ---------------------------------------------------------------- steps

    private String getServerPublicKey(String token) throws Exception {
        String url = HOST + "/app2/api/v2/security/key?token=" + URLEncoder.encode(token, "UTF-8");
        JSONObject r = http("GET", url, null);
        if (!ok(r)) throw new IllegalStateException("获取服务端公钥失败: " + r);
        Object d = r.opt("data");
        String key;
        if (d instanceof String) key = (String) d;
        else if (d instanceof JSONObject) key = firstNonEmpty((JSONObject) d, "publicKey", "key", "value");
        else key = "";
        key = key.replace("-----BEGIN PUBLIC KEY-----", "")
                 .replace("-----END PUBLIC KEY-----", "")
                 .replaceAll("\\s", "");
        if (key.isEmpty()) throw new IllegalStateException("服务端公钥为空: " + r);
        return key;
    }

    /** 明文表单 POST：token + 各字段平铺（部分 dk 接口不吃加密信封 s） */
    private JSONObject postPlain(String path, String token, TreeMap<String, Object> fields) throws Exception {
        StringBuilder sb = new StringBuilder("token=").append(URLEncoder.encode(token, "UTF-8"));
        for (Map.Entry<String, Object> e : fields.entrySet()) {
            Object v = e.getValue();
            if (v == null) continue;
            sb.append('&').append(URLEncoder.encode(e.getKey(), "UTF-8"))
              .append('=').append(URLEncoder.encode(String.valueOf(v), "UTF-8"));
        }
        return http("POST", HOST + path, sb.toString());
    }

    private JSONObject post(String path, String token, PublicKey serverKey, TreeMap<String, Object> raw) throws Exception {
        TreeMap<String, Object> params = new TreeMap<>(raw);
        params.put("nonce", V2Protocol.createNonce());
        String sign = V2Protocol.privateKeySign(params, keyPair().getPrivate());
        params.put("privateKeySign", sign);
        String s = V2Protocol.encodeEnvelope(params, serverKey);
        String body = "token=" + URLEncoder.encode(token, "UTF-8") + "&s=" + URLEncoder.encode(s, "UTF-8");
        JSONObject r = http("POST", HOST + path, body);
        if (r.optInt("code", -1) == 401 || r.optInt("status_code", 0) == 401) {
            throw new IllegalStateException("登录态失效，请重新登录");
        }
        return r;
    }

    // ---------------------------------------------------------------- keys

    private KeyPair cachedKp;

    private KeyPair keyPair() throws Exception {
        if (cachedKp != null) return cachedKp;
        String priv = sp.getString("priv", "");
        String pub = sp.getString("pub", "");
        if (!priv.isEmpty() && !pub.isEmpty()) {
            try {
                KeyFactory kf = KeyFactory.getInstance("RSA");
                PrivateKey p = kf.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(priv)));
                PublicKey q = kf.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(pub)));
                cachedKp = new KeyPair(q, p);
                return cachedKp;
            } catch (Exception e) {
                SxLog.w(TAG, "stored keypair broken, regenerating", e);
            }
        }
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048, new SecureRandom());
        KeyPair kp = g.generateKeyPair();
        sp.edit()
                .putString("priv", Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded()))
                .putString("pub", Base64.getEncoder().encodeToString(kp.getPublic().getEncoded()))
                .remove("publicKeyId")
                .apply();
        cachedKp = kp;
        return kp;
    }

    private static PublicKey parsePublicKey(String b64) throws Exception {
        byte[] der = Base64.getDecoder().decode(b64);
        return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
    }

    private static byte[] rsaDecrypt(PrivateKey key, String b64) throws Exception {
        String s = b64.replaceAll("\\s", "");
        byte[] all;
        try {
            all = Base64.getDecoder().decode(s);
        } catch (Exception e) {
            // 少数环境返回 hex
            all = V2Crypto.hexToBytes(s);
        }
        Cipher c;
        try {
            c = Cipher.getInstance("RSA/None/PKCS1Padding");
        } catch (Exception e) {
            c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        }
        c.init(Cipher.DECRYPT_MODE, key);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int block = 256; // RSA-2048
        if (all.length <= block) {
            out.write(c.doFinal(all));
        } else {
            for (int off = 0; off < all.length; off += block) {
                out.write(c.doFinal(all, off, Math.min(block, all.length - off)));
            }
        }
        return out.toByteArray();
    }

    // ---------------------------------------------------------------- user

    /** userId 优先取本地缓存；否则从车辆列表接口抓取（大小写/嵌套位置自适应）。 */
    private String resolveUserId(String token) {
        String uid = carPrefs().getString("userId", "");
        if (!uid.isEmpty()) return uid;
        try {
            JSONObject cars = http("GET", HOST + "/app2/api/user/cars?type=0&token="
                    + URLEncoder.encode(token, "UTF-8"), null);
            SxLog.i(TAG, "cars code=" + cars.opt("code") + " status=" + cars.opt("status_code")
                    + " topKeys=" + keySet(cars));
            Object d = cars.opt("data");
            if (d instanceof JSONArray) {
                JSONArray arr = (JSONArray) d;
                SxLog.i(TAG, "cars data size=" + arr.length());
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    SxLog.i(TAG, "cars[" + i + "] keys=" + keySet(o));
                    String u = deepFindUserId(o);
                    if (!u.isEmpty()) {
                        carPrefs().edit().putString("userId", u).apply();
                        SxLog.i(TAG, "userId resolved from cars[" + i + "]");
                        return u;
                    }
                }
            } else if (d instanceof JSONObject) {
                SxLog.i(TAG, "cars data keys=" + keySet((JSONObject) d));
                String u = deepFindUserId((JSONObject) d);
                if (!u.isEmpty()) {
                    carPrefs().edit().putString("userId", u).apply();
                    SxLog.i(TAG, "userId resolved from cars.data");
                    return u;
                }
            } else {
                SxLog.i(TAG, "cars data=" + (d == null ? "null" : d.getClass().getSimpleName()));
            }
            String u = deepFindUserId(cars);
            if (!u.isEmpty()) {
                carPrefs().edit().putString("userId", u).apply();
                SxLog.i(TAG, "userId resolved from cars root");
                return u;
            }
        } catch (Exception e) {
            SxLog.w(TAG, "resolve userId failed", e);
        }
        return "";
    }

    private String phoneType() {
        return (Build.MANUFACTURER + "," + Build.MODEL).toUpperCase(java.util.Locale.ROOT);
    }

    /** 设备信息：按 DeviceInfo 字段名组装，服务端只校验关键项 */
    private String deviceInfoJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("deviceId", deviceId());
            o.put("appId", APP_ID);
            o.put("phoneType", phoneType());
            o.put("osVersion", "Android " + Build.VERSION.RELEASE);
            o.put("sdkVersion", Build.VERSION.SDK_INT);
        } catch (Exception ignored) { SxLog.quiet("V2KeyProvisioner", ignored); }
        return o.toString();
    }

    /** 日志用：截断超长响应，避免把大段密文刷进 logcat */
    private static String trunc(String s) {
        if (s == null) return "null";
        return s.length() <= 600 ? s : s.substring(0, 600) + "…(" + s.length() + ")";
    }

    private static String keySet(JSONObject o) {        if (o == null) return "[]";
        StringBuilder sb = new StringBuilder("[");
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            sb.append(it.next()).append(',');
        }
        return sb.append(']').toString();
    }

    /** 递归找形如 userId / user_id / ownerId 的字段（跳过签名与公钥类字段）。 */
    private static String deepFindUserId(Object node) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                String lk = k.toLowerCase().replace("_", "");
                if ((lk.equals("userid") || lk.equals("ownerid") || lk.equals("memberid")
                        || lk.equals("accountid") || lk.equals("uid"))) {
                    String v = o.optString(k, "");
                    if (!v.isEmpty() && !"null".equals(v) && !"0".equals(v)) return v;
                }
            }
            it = o.keys();
            while (it.hasNext()) {
                String v = deepFindUserId(o.opt(it.next()));
                if (!v.isEmpty()) return v;
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String v = deepFindUserId(a.opt(i));
                if (!v.isEmpty()) return v;
            }
        }
        return "";
    }

    // ---------------------------------------------------------------- parse key

    private static int protocolTypeOf(JSONObject k) {
        // 钥匙类型为手机钱包类时，云端协议标识固定取值；缺省按该类处理
        return 1 << 1 | 1;
    }

    private static JSONObject pickOwnerKey(JSONArray keys) {
        if (keys == null) return null;
        JSONObject fallback = null;
        for (int i = 0; i < keys.length(); i++) {
            JSONObject k = keys.optJSONObject(i);
            if (k == null) continue;
            int protocol = k.optInt("protocolType", protocolTypeOf(k));
            int cardType = k.optInt("cardType", -1);
            if (protocol != 3 && protocol != 4) continue;
            if (cardType == 0) return k; // 车主钥匙
            if (fallback == null) fallback = k;
        }
        return fallback;
    }

    /** 返回 [cardId, cardInfo]，两者都来自 cardInfoEnc 解密结果（cardId 缺失时回退云端字段）。 */
    private static String[] pickCard(JSONObject picked, byte[] plain) {
        String text = new String(plain, StandardCharsets.UTF_8).trim();
        String id = "", info = "";
        try {
            JSONObject o = new JSONObject(text);
            id = firstNonEmpty(o, "cardID", "cardId", "id");
            info = firstNonEmpty(o, "value", "cardInfo", "cardInfoValue");
        } catch (Exception ignored) { SxLog.quiet("V2KeyProvisioner", ignored); }
        if (info.isEmpty()) {
            for (String sep : new String[]{":", "|", ",", ";"}) {
                int i = text.indexOf(sep);
                if (i > 0 && i < text.length() - 1) {
                    String left = text.substring(0, i).trim();
                    String right = text.substring(i + 1).trim();
                    if (isHex(right)) {
                        if (id.isEmpty() && isHex(left)) id = left;
                        info = right;
                        break;
                    }
                }
            }
        }
        if (info.isEmpty() && isHex(text)) info = text;
        if (id.isEmpty()) id = firstNonEmpty(picked, "cardId", "cardID");
        if (info.isEmpty()) info = V2Crypto.bytesToHex(plain, false);
        return new String[]{normalizeHex(id), normalizeHex(info)};
    }

    private static String pickCardId(JSONObject picked, byte[] plain) {
        return pickCard(picked, plain)[0];
    }

    private static String pickCardInfo(byte[] plain) {
        return pickCard(null, plain)[1];
    }

    private static String pickDKey(byte[] plain) {
        String text = new String(plain, StandardCharsets.UTF_8).trim();
        if (isHex(text) && text.length() >= 32) return text.substring(0, 32).toLowerCase();
        try {
            JSONObject o = new JSONObject(text);
            String v = firstNonEmpty(o, "dKey", "dkey", "value");
            if (isHex(v)) return normalizeHex(v);
        } catch (Exception ignored) { SxLog.quiet("V2KeyProvisioner", ignored); }
        if (plain.length >= 16) {
            byte[] k = new byte[16];
            System.arraycopy(plain, 0, k, 0, 16);
            return V2Crypto.bytesToHex(k, false);
        }
        return "";
    }

    // ---------------------------------------------------------------- util

    /**
     * CCC 车主钥匙激活第一步：`/app2/api/dk/ccc/activate-key`。
     * 官方流程为「钥匙下载完 → 人在车上、整车上电 → 点连接车辆蓝牙 → 激活」，
     * 服务端会同时把配对口令下发给车机（无需车内输入）。返回服务端原始应答。
     */
    public JSONObject cccActivate() throws Exception {
        String token = carPrefs().getString("token", "");
        String carId = carPrefs().getString("carId", "");
        if (token == null || token.isEmpty()) throw new IllegalStateException("未登录");
        String url = HOST + "/app2/api/dk/ccc/activate-key?token=" + URLEncoder.encode(token, "UTF-8")
                + "&carId=" + URLEncoder.encode(carId, "UTF-8");
        return httpJson("POST", url, "{}");
    }

    private JSONObject httpJson(String method, String url, String json) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(15000);
        c.setReadTimeout(25000);
        c.setRequestProperty("User-Agent", "okhttp/4.12.0");
        c.setRequestProperty("Accept", "application/json");
        if (json != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] b = json.getBytes(StandardCharsets.UTF_8);
            c.setRequestProperty("Content-Length", String.valueOf(b.length));
            OutputStream os = c.getOutputStream();
            os.write(b);
            os.flush();
            os.close();
        }
        int code = c.getResponseCode();
        InputStream in = code >= 200 && code < 400 ? c.getInputStream() : c.getErrorStream();
        String data = "";
        if (in != null) {
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            data = sb.toString();
        }
        c.disconnect();
        try {
            return new JSONObject(data).put("_http", code);
        } catch (Exception e) {
            return new JSONObject().put("raw", data).put("_http", code);
        }
    }

    private JSONObject http(String method, String url, String form) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", "okhttp/4.12.0");
        c.setRequestProperty("Accept", "application/json");
        if (form != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            byte[] b = form.getBytes(StandardCharsets.UTF_8);
            c.setRequestProperty("Content-Length", String.valueOf(b.length));
            OutputStream os = c.getOutputStream();
            os.write(b);
            os.flush();
            os.close();
        }
        int code = c.getResponseCode();
        String encHeader = c.getHeaderField("X-Content-Encrypted");
        InputStream in = code >= 200 && code < 400 ? c.getInputStream() : c.getErrorStream();
        String data = "";
        if (in != null) {
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            data = sb.toString();
        }
        c.disconnect();
        try {
            JSONObject o = new JSONObject(data);
            if (encHeader != null) o.put("_enc", encHeader);
            return o;
        } catch (Exception e) {
            JSONObject o = new JSONObject().put("raw", data).put("http", code);
            if (encHeader != null) o.put("_enc", encHeader);
            return o;
        }
    }

    private static boolean ok(JSONObject r) {
        if (r == null) return false;
        if (r.optBoolean("success", false)) return true;
        if (r.has("code") && r.optInt("code", -1) == 0) return true;
        if (r.has("status_code") && "0".equals(r.optString("status_code"))) return true;
        return false;
    }

    private static JSONObject dataOf(JSONObject r) {
        Object d = r == null ? null : r.opt("data");
        if (d instanceof JSONObject) return (JSONObject) d;
        if (d instanceof String) {
            try { return new JSONObject((String) d); } catch (Exception ignored) { SxLog.quiet("V2KeyProvisioner", ignored); }
        }
        return new JSONObject();
    }

    private static JSONArray asArray(JSONObject r) {
        if (r == null) return null;
        Object d = r.opt("data");
        if (d instanceof String) {
            String s = ((String) d).trim();
            if (s.startsWith("[")) {
                try { return new JSONArray(s); } catch (Exception ignored) { SxLog.quiet("V2KeyProvisioner", ignored); }
            } else if (s.startsWith("{")) {
                try { d = new JSONObject(s); } catch (Exception ignored) { SxLog.quiet("V2KeyProvisioner", ignored); }
            }
        }
        if (d instanceof JSONArray) return (JSONArray) d;
        JSONObject o = d instanceof JSONObject ? (JSONObject) d : r;
        JSONArray a = o.optJSONArray("list");
        if (a != null) return a;
        a = o.optJSONArray("keys");
        if (a != null) return a;
        a = o.optJSONArray("records");
        return a;
    }

    private static TreeMap<String, Object> params(String... kv) {
        TreeMap<String, Object> m = new TreeMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private String deviceId() {
        String id = sp.getString("deviceId", "");
        if (!id.isEmpty()) return id;
        // 16 字节随机标识，与 GPD 里的 cardSEID 完全一致
        byte[] raw = new byte[16];
        new SecureRandom().nextBytes(raw);
        id = V2Crypto.bytesToHex(raw, true);
        sp.edit().putString("deviceId", id).apply();
        return id;
    }

    private SharedPreferences carPrefs() {
        return ctx.getSharedPreferences(PREF_CAR, Context.MODE_PRIVATE);
    }

    private static String firstNonEmpty(JSONObject o, String... keys) {
        if (o == null) return "";
        for (String k : keys) {
            String v = o.optString(k, "");
            if (!v.isEmpty() && !"null".equals(v)) return v;
        }
        return "";
    }

    private static String normalizeHex(String s) {
        return s.replaceAll("[^0-9a-fA-F]", "").toLowerCase();
    }

    private static boolean isHex(String s) {
        if (s == null || s.isEmpty()) return false;
        String t = s.trim();
        return t.matches("[0-9a-fA-F]+") && (t.length() % 2 == 0);
    }

    private static String mask(String s) {
        if (s == null || s.length() <= 4) return "****";
        return s.substring(0, 2) + "****" + s.substring(s.length() - 2);
    }

    private static JSONObject summarize(JSONObject d) {
        JSONObject o = new JSONObject();
        try {
            o.put("keyId", d.optString("keyId", ""));
            o.put("protocolType", d.optInt("protocolType", 0));
            o.put("cardInfoEncLen", d.optString("cardInfoEnc", "").length());
            o.put("dkeyEncLen", d.optString("dkeyEnc", "").length());
            o.put("bleMac", d.optString("bleMac", ""));
        } catch (Exception ignored) { SxLog.quiet("V2KeyProvisioner", ignored); }
        return o;
    }

    private static JSONObject summarizeKey(V2KeyMaterial m) {
        JSONObject o = new JSONObject();
        try {
            o.put("cardSeid", m.cardSeid);
            o.put("cardId", m.cardId);
            o.put("cardInfoLen", m.cardInfo.length());
            o.put("dKey", m.dKey);
            o.put("bleMac", m.bleMac == null ? "" : m.bleMac);
            o.put("protocolType", m.protocolType);
        } catch (Exception ignored) { SxLog.quiet("V2KeyProvisioner", ignored); }
        return o;
    }
}
