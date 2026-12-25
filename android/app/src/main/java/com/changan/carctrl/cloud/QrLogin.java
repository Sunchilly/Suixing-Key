package com.changan.carctrl.cloud;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.util.Base64;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import io.github.aw1y2z.changan.data.DkCore;

/**
 * 扫码登录（长安开放平台 OAuth 二维码授权）。
 *
 * 流程（开放平台标准二维码授权，其它接口不可替代）：
 *  1) POST {base}/oauth/api/qrcode/generate  -> 响应头 qrcode_id + 响应体二维码图片
 *  2) GET  {base}/oauth/api/qrcode/getQrcodeStatusNoBackend?qrcodeId&timestamp&nonce&sign
 *     data.result: unauthorized / scanned / authorized；authorized 时带 data.code
 *  3) POST {base}/oauth/token  (client_id/client_secret/grant_type=authorization_code/redict_uri=/code)
 *     -> access_token / refresh_token / secret_key / uid
 *
 * 签名：参数按 key 升序（TreeMap）→ 追加 appKey=client_secret → 拼 k=v& → SHA-256 → 大写十六进制。
 * client_id / client_secret 不落源码，运行时从 native libdkcore.so 的字符串表取（str 15 / 16）。
 */
public final class QrLogin {
    private static final String TAG = "QrLogin";
    public static final String PREF = "carctrl";

    private final Context ctx;
    private final SharedPreferences sp;

    public QrLogin(Context ctx) {
        this.ctx = ctx;
        this.sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        try { ctxRef.set(ctx.getApplicationContext()); } catch (Throwable ignore) {}
    }

    /* ---------------- 取参数 ---------------- */

    private static String str(int i) {
        try {
            String s = DkCore.INSTANCE.str(i);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 开放平台地址，native 表里没有时退回公开域名。 */
    private static String base() {
        String h = str(0);
        if (h == null || h.isEmpty() || !h.startsWith("http")) h = "https://open.iov.changan.com.cn";
        while (h.endsWith("/")) h = h.substring(0, h.length() - 1);
        return h;
    }

    /**
     * 应用凭据：优先用 assets/keys/appkeys.json 里的自有开放平台应用（oaClientId/oaClientSecret），
     * 缺省才回退 native 串表（内置串表那对）。这样正规化接入时只改配置、不动代码。
     */
    private static String clientId() { return key("oaClientId", 15); }

    private static String clientSecret() { return key("oaClientSecret", 16); }

    private static String key(String name, int idx) {
        try {
            java.io.InputStream in = ctxRef.get().getAssets().open("keys/appkeys.json");
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            String v = new org.json.JSONObject(bo.toString("UTF-8")).optString(name, "").trim();
            if (!v.isEmpty()) return v;
        } catch (Throwable ignore) {
        }
        return str(idx);
    }

    /** 静态方法取 assets 用：实例化时登记当前 Context（Application 级）。 */
    private static final java.util.concurrent.atomic.AtomicReference<Context> ctxRef =
            new java.util.concurrent.atomic.AtomicReference<>();

    private static String nonce() {
        String n = str(14);
        if (n != null && !n.isEmpty() && n.length() <= 64) return n;
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private String deviceId() {
        try {
            String id = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ANDROID_ID);
            return id == null ? "" : id;
        } catch (Throwable t) {
            return "";
        }
    }

    /* ---------------- 签名 ---------------- */

    private static String sign(Map<String, Object> params) throws Exception {
        TreeMap<String, Object> t = new TreeMap<>();
        for (Map.Entry<String, Object> e : params.entrySet()) {
            String k = e.getKey();
            if ("sign".equals(k) || e.getValue() == null) continue;
            t.put(k, e.getValue());
        }
        t.put("appKey", clientSecret());
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Object> e : t.entrySet()) {
            sb.append(e.getKey()).append('=').append(String.valueOf(e.getValue())).append('&');
        }
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] d = md.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : d) hex.append(String.format("%02x", b));
        return hex.toString().toUpperCase(Locale.ROOT);
    }

    /* ---------------- 1. 生成二维码 ---------------- */

    /** @return {ok, qrcodeId, image(base64 PNG), error?} */
    public JSONObject start() {
        JSONObject out = new JSONObject();
        try {
            if (clientId().isEmpty() || clientSecret().isEmpty()) {
                return out.put("ok", false).put("error", "native 字符串表取不到 client_id/client_secret（libdkcore.so 未加载？）");
            }
            LinkedParams p = new LinkedParams();
            p.add("client_id", clientId());
            p.add("device_id", deviceId());
            p.add("size", "L");
            p.add("state", "OPPOWATCH");
            p.add("timestamp", String.valueOf(System.currentTimeMillis() / 1000));
            p.add("nonce", nonce());
            p.add("sign", sign(p.asMap()));
            p.add("appCode", "usercenter");

            URL u = new URL(base() + "/oauth/api/qrcode/generate");
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            c.setRequestProperty("User-Agent", "okhttp/4.12.0");
            byte[] body = p.encode().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = c.getOutputStream()) { os.write(body); }

            int code = c.getResponseCode();
            String qid = c.getHeaderField("qrcode_id");
            if (qid == null || qid.isEmpty()) qid = c.getHeaderField("qrcode-id");
            byte[] img = readResponse(c);
            Log.i(TAG, "generate http=" + code + " qid=" + qid + " imgLen=" + (img == null ? -1 : img.length));
            if (qid == null || qid.isEmpty() || img == null || img.length == 0) {
                return out.put("ok", false).put("error", "二维码获取失败：http=" + code + " qrcode_id=" + qid);
            }
            return out.put("ok", true).put("qrcodeId", qid)
                    .put("image", Base64.encodeToString(img, Base64.NO_WRAP));
        } catch (Throwable t) {
            Log.w(TAG, "start failed", t);
            try { return out.put("ok", false).put("error", "二维码获取失败：" + t); } catch (Exception ignore) { return out; }
        }
    }

    /* ---------------- 2. 轮询状态 ---------------- */

    /** @return {state: unauthorized|scanned|authorized, code?} */
    public JSONObject poll(String qrcodeId) {
        JSONObject out = new JSONObject();
        try {
            TreeMap<String, Object> p = new TreeMap<>();
            p.put("qrcodeId", qrcodeId);
            p.put("timestamp", String.valueOf(System.currentTimeMillis() / 1000));
            p.put("nonce", nonce());
            String s = sign(p);
            StringBuilder q = new StringBuilder(base()).append("/oauth/api/qrcode/getQrcodeStatusNoBackend?");
            for (Map.Entry<String, Object> e : p.entrySet()) {
                q.append(encode(e.getKey())).append('=').append(encode(String.valueOf(e.getValue()))).append('&');
            }
            q.append("sign=").append(encode(s));

            HttpURLConnection c = (HttpURLConnection) new URL(q.toString()).openConnection();
            c.setRequestMethod("GET");
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", "okhttp/4.12.0");
            String text = new String(readResponse(c), StandardCharsets.UTF_8);
            JSONObject r = new JSONObject(text);
            if (r.optInt("code", -1) != 0) return out.put("state", "unauthorized");
            Object data = r.opt("data");
            JSONObject d = null;
            if (data instanceof JSONObject) d = (JSONObject) data;
            else if (data instanceof String) {
                try { d = new JSONObject(((String) data).replace("\\", "")); } catch (Throwable ignore) {}
            }
            if (d == null) return out.put("state", "unauthorized");
            String result = d.optString("result");
            if ("authorized".equals(result)) return out.put("state", "authorized").put("code", d.optString("code"));
            return out.put("state", "scanned".equals(result) ? "scanned" : "unauthorized");
        } catch (Throwable t) {
            Log.w(TAG, "poll failed", t);
            try { return out.put("state", "unauthorized").put("error", String.valueOf(t)); } catch (Exception ignore) { return out; }
        }
    }

    /* ---------------- 3. code 换 token ---------------- */

    public JSONObject exchange(String code) {
        JSONObject out = new JSONObject();
        try {
            LinkedParams p = new LinkedParams();
            p.add("client_id", clientId());
            p.add("client_secret", clientSecret());
            p.add("grant_type", "authorization_code");
            p.add("redict_uri", "");
            p.add("code", code);

            HttpURLConnection c = (HttpURLConnection) new URL(base() + "/oauth/token").openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            c.setRequestProperty("User-Agent", "okhttp/4.12.0");
            try (OutputStream os = c.getOutputStream()) { os.write(p.encode().getBytes(StandardCharsets.UTF_8)); }

            String text = new String(readResponse(c), StandardCharsets.UTF_8);
            JSONObject r = new JSONObject(text);
            String at = r.optString("access_token");
            if (at.isEmpty()) return out.put("ok", false).put("error", "换取 token 失败：" + text);
            String rt = r.optString("refresh_token");
            String sk = r.optString("secret_key");
            String uid = r.optString("uid", r.optString("userId", r.optString("user_id", "")));
            // 开放平台 token 与 app2 账号态不是同一套：实测拿去调 /app2 会返回「token已过期」。
            // 因此只存 qr_* 独立键，绝不覆盖短信登录的 token / refresh。
            SharedPreferences.Editor ed = sp.edit()
                    .putString("qr_token", at)
                    .putString("qr_refresh", rt)
                    .putString("qr_secret", sk)
                    .putLong("qr_expiresAt", System.currentTimeMillis() + r.optLong("expires_in", 7200) * 1000);
            if (!uid.isEmpty()) ed.putString("qr_uid", uid);
            ed.apply();
            Log.i(TAG, "token ok uid=" + uid + " len=" + at.length());
            return out.put("ok", true).put("userId", uid);
        } catch (Throwable t) {
            Log.w(TAG, "exchange failed", t);
            try { return out.put("ok", false).put("error", "换取 token 异常：" + t); } catch (Exception ignore) { return out; }
        }
    }

    /* ---------------- 工具 ---------------- */

    private static String encode(String s) throws Exception { return URLEncoder.encode(s, "UTF-8"); }

    /** 读响应体：2xx 走 inputStream，其余走 errorStream（都为空时返回空数组）。 */
    private static byte[] readResponse(HttpURLConnection c) {
        try {
            InputStream in = c.getInputStream();
            return readAll(in);
        } catch (Throwable t) {
            try {
                InputStream es = c.getErrorStream();
                return es == null ? new byte[0] : readAll(es);
            } catch (Throwable t2) {
                return new byte[0];
            }
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        if (in == null) return new byte[0];
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        in.close();
        return bo.toByteArray();
    }

    /** 保序表单参数（服务端对顺序不敏感，仅保证 sign 覆盖与发送一致）。 */
    private static final class LinkedParams {
        private final java.util.LinkedHashMap<String, String> m = new java.util.LinkedHashMap<>();
        void add(String k, String v) { m.put(k, v == null ? "" : v); }
        Map<String, Object> asMap() {
            Map<String, Object> o = new java.util.HashMap<>();
            for (Iterator<Map.Entry<String, String>> it = m.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<String, String> e = it.next();
                if (!"sign".equals(e.getKey())) o.put(e.getKey(), e.getValue());
            }
            return o;
        }
        String encode() throws Exception {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : m.entrySet()) {
                if (sb.length() > 0) sb.append('&');
                sb.append(URLEncoder.encode(e.getKey(), "UTF-8")).append('=')
                        .append(URLEncoder.encode(e.getValue(), "UTF-8"));
            }
            return sb.toString();
        }
    }
}
