package com.changan.carctrl.cloud;

import com.changan.carctrl.SxLog;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import io.github.aw1y2z.changan.data.DkCore;

/**
 * 开放平台网关（openc-apigw）：扫码 OAuth 的 access_token + secret_key 即可读车况、下发控车。
 *
 * 签名：
 *   headers = {X-VCS-User-Access-Token: token, X-VCS-Timestamp: ms, X-VCS-Nonce: "WYYL"}
 *   canonical = METHOD \n PATH \n QUERY \n (小写k:v\n 升序) \n sha256hex(body)
 *   Authorization = "VCS-HMAC-SHA256 Signature=" + hex(HMAC-SHA256(secret_key,
 *                   "VCS-HMAC-SHA256\n" + ts + "\n" + sha256hex(canonical)))
 */
public class OpenApi {
    private static final String TAG = "OpenApi";
    /** 与 BleEngine 口径对齐：单条网络请求 15s，控车轮询总时长 45s（短于 BLE 25s 之外的兜底）。 */
    public static final long POLL_MAX_MS = 45000L;
    private static final long POLL_STEP_MS = 3000L;
    private final Context ctx;
    private final SharedPreferences sp;
    private final int timeoutMs;

    public OpenApi(Context c) { this(c, 15000); }

    public OpenApi(Context c, int timeout) {
        ctx = c;
        sp = c.getSharedPreferences("carctrl", Context.MODE_PRIVATE);
        timeoutMs = timeout > 0 ? timeout : 15000;
    }

    /** 扫码授权失效（HTTP 401/403 或业务码鉴权失败）：调用方据此提示重新扫码。 */
    public static class AuthExpired extends Exception {
        public AuthExpired(String m) { super(m); }
    }

    private static String str(int i) {
        try {
            String s = DkCore.INSTANCE.str(i);
            return s == null ? "" : s;
        } catch (Throwable e) {
            return "";
        }
    }

    private String host() { return str(0); }
    private String controlBase() { return trimSlash(str(3)); }
    private String statusPath() { return str(4); }
    private String hToken() { return str(9); }
    private String hTs() { return str(10); }
    private String hNonce() { return str(11); }
    private String nonce() { return str(14); }

    private String token() { return sp.getString("qr_token", ""); }
    private String secret() { return sp.getString("qr_secret", ""); }
    public String uid() { return sp.getString("qr_uid", ""); }

    private static String trimSlash(String s) {
        String r = s == null ? "" : s;
        while (r.endsWith("/")) r = r.substring(0, r.length() - 1);
        return r;
    }

    private static String sha256hex(String s) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] d = md.digest((s == null ? "" : s).getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static String hmacHex(String key, String msg) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] out = mac.doFinal(msg.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : out) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s == null ? "" : s, "UTF-8");
    }

    /** 组签名头 + 发请求，返回响应文本 */
    private String call(String method, String path, Map<String, String> query, String body) throws Exception {
        String tk = token(), sk = secret();
        if (tk.isEmpty()) throw new IllegalStateException("没有扫码 token，请先扫码登录");
        if (sk.isEmpty()) throw new IllegalStateException("没有 secret_key，请重新扫码");

        String ts = String.valueOf(System.currentTimeMillis());
        LinkedHashMap<String, String> headers = new LinkedHashMap<>();
        headers.put(hToken(), tk);
        headers.put(hTs(), ts);
        headers.put(hNonce(), nonce());

        // 查询串（key 不编码、value 编码；按 key 排序由入参 Map 保证稳定）
        StringBuilder qs = new StringBuilder();
        if (query != null) {
            for (Map.Entry<String, String> e : query.entrySet()) {
                if (qs.length() > 0) qs.append('&');
                qs.append(e.getKey()).append('=').append(enc(e.getValue()));
            }
        }

        // 头规范化：key 小写，按忽略大小写升序，逐条 "k:v\n"
        TreeMap<String, String> sorted = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        sorted.putAll(headers);
        StringBuilder hc = new StringBuilder();
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            hc.append(e.getKey().toLowerCase(Locale.ROOT)).append(':').append(e.getValue()).append('\n');
        }

        String canonical = method.toUpperCase(Locale.ROOT) + "\n" + path + "\n" + qs + "\n"
                + hc + "\n" + sha256hex(body == null ? "" : body);
        String signed = "VCS-HMAC-SHA256\n" + ts + "\n" + sha256hex(canonical);
        String auth = "VCS-HMAC-SHA256 Signature=" + hmacHex(sk, signed);

        String url = host() + path + (qs.length() > 0 ? ("?" + qs) : "");
        Log.i(TAG, method + " " + url);
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(timeoutMs);
        conn.setReadTimeout(timeoutMs);
        for (Map.Entry<String, String> e : headers.entrySet()) conn.setRequestProperty(e.getKey(), e.getValue());
        conn.setRequestProperty("Authorization", auth);
        conn.setRequestProperty("User-Agent", "okhttp/4.12.0");
        if (body != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            conn.setRequestProperty("Content-Length", String.valueOf(b.length));
            OutputStream os = conn.getOutputStream();
            os.write(b);
            os.flush();
            os.close();
        }
        int code = conn.getResponseCode();
        InputStream in = code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) {
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
        }
        String resp = sb.toString();
        Log.i(TAG, "http=" + code + " resp=" + (resp.length() > 500 ? resp.substring(0, 500) : resp));
        if (code == 401 || code == 403) {
            sp.edit().putString("qr_token", "").apply();
            throw new AuthExpired("扫码授权已失效（http=" + code + "），请重新扫码登录");
        }
        if (isAuthCode(resp)) {
            sp.edit().putString("qr_token", "").apply();
            throw new AuthExpired("扫码授权已失效，请重新扫码登录");
        }
        return resp;
    }

    /** 业务层鉴权失败（token 过期/无效）：清 token 让 UI 走重新扫码，而不是无限报错。 */
    private static boolean isAuthCode(String resp) {
        try {
            JSONObject o = new JSONObject(resp);
            int c = o.optInt("code", 0);
            String m = o.optString("msg", "").toLowerCase(Locale.ROOT);
            if (c == 401 || c == 403 || c == 10001 || c == 10401) return true;
            return m.contains("token") && (m.contains("过期") || m.contains("失效") || m.contains("expire"));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 车况：GET /openc-apigw/shtu/api/v2/open/car/get-car-condition-map?carId=
     * 返回原始 {code,msg,data}。
     */
    public JSONObject status(String carId) throws Exception {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("carId", carId);
        return new JSONObject(call("GET", statusPath(), q, null));
    }

    /**
     * 车况归一：把开放平台的 data 映射成 App 内统一的 carStatus 结构，
     * 让 NearUnlockService/Widget/CarState 这些消费方不必区分数据源。
     */
    public JSONObject statusNormalized(String carId) throws Exception {
        JSONObject r = status(carId);
        JSONObject out = new JSONObject()
            .put("code", r.optInt("code", -1))
            .put("msg", r.optString("msg", ""))
            .put("src", "openapi");
        Object data = r.opt("data");
        JSONObject car = new JSONObject();
        if (data instanceof JSONObject) {
            car = (JSONObject) data;
        } else if (data instanceof String) {
            try { car = new JSONObject((String) data); } catch (Exception ignored) { SxLog.quiet("OpenApi", ignored); }
        }
        out.put("carStatus", car);
        out.put("data", data == null ? JSONObject.NULL : data);
        return out;
    }

    /** 控车：POST /openc-apigw/vrtm-agent/api/v2/open/car-control/{path} + 轮询结果 */
    public JSONObject control(String carId, String cmd, String path, String argsJson) throws Exception {
        JSONObject body = new JSONObject()
                .put("mapArgsJson", argsJson == null ? "" : argsJson)
                .put("senderType", "APP")
                .put("cmd", cmd)
                .put("carId", carId);
        JSONObject r = new JSONObject(call("POST", controlBase() + "/" + path, null, body.toString()));
        JSONObject out = new JSONObject().put("send", r);
        if (r.optInt("code", -1) != 0) return out.put("ok", false).put("msg", r.optString("msg", "下发失败"));
        Object data = r.opt("data");
        String taskId = data instanceof JSONObject ? ((JSONObject) data).optString("taskId")
                : (data instanceof String ? (String) data : "");
        out.put("taskId", taskId);
        if (taskId.isEmpty()) return out.put("ok", false).put("msg", "未返回 taskId");

        long deadline = System.currentTimeMillis() + POLL_MAX_MS;
        String last = "";
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(POLL_STEP_MS);
            Map<String, String> q = new LinkedHashMap<>();
            q.put("taskId", taskId);
            JSONObject res = new JSONObject(call("GET", controlBase() + "/get-control-result", q, null));
            out.put("result", res);
            if (res.optInt("code", -1) != 0) {
                return out.put("ok", false).put("msg", res.optString("msg", "查询执行结果失败"));
            }
            last = statusOf(res);
            Boolean okv = judge(last);
            if (okv != null) return out.put("ok", okv).put("status", last);
        }
        return out.put("ok", false).put("status", "timeout").put("msg", "执行超时（" + (POLL_MAX_MS / 1000) + "s），车辆可能未响应");
    }

    private static String statusOf(JSONObject res) {
        Object d = res.opt("data");
        if (d instanceof JSONObject) {
            JSONObject o = (JSONObject) d;
            String s = o.optString("status", o.optString("taskStatus", o.optString("result", "")));
            return s.trim();
        }
        return d instanceof String ? ((String) d).trim() : "";
    }

    /**
     * 终态判定：只有明确的成功才 ok=true，明确的失败 ok=false，
     * 其余（含空/progressing/未知枚举）返回 null 继续轮询到超时，绝不把 failed 当成功。
     */
    private static Boolean judge(String s) {
        if (s == null || s.isEmpty()) return null;
        String v = s.toLowerCase(Locale.ROOT);
        if (v.contains("fail") || v.contains("error") || v.equals("false") || v.equals("-1")
                || v.contains("cancel") || v.contains("reject")) return Boolean.FALSE;
        if (v.equals("success") || v.equals("succeed") || v.equals("succeeded")
                || v.equals("ok") || v.equals("1") || v.equals("finish") || v.contains("成功")) return Boolean.TRUE;
        return null;
    }

    /** 常用指令映射（对照 ControlAction：驼峰=下发 cmd，首字母小写=路径） */
    public static String[] cmdOf(String name) {
        String n = name == null ? "" : name.trim();
        if (n.equalsIgnoreCase("unlock") || n.equals("解锁") || n.equalsIgnoreCase("UnLockDoor") || n.equalsIgnoreCase("unLockDoor"))
            return new String[]{"UnLockDoor", "unLockDoor"};
        if (n.equalsIgnoreCase("lock") || n.equals("锁车") || n.equalsIgnoreCase("LockDoor") || n.equalsIgnoreCase("lockDoor"))
            return new String[]{"LockDoor", "lockDoor"};
        if (n.equalsIgnoreCase("start") || n.equals("远程启动") || n.equalsIgnoreCase("OpenEngine") || n.equalsIgnoreCase("openEngine"))
            return new String[]{"OpenEngine", "openEngine"};
        if (n.equalsIgnoreCase("stop") || n.equals("熄火") || n.equalsIgnoreCase("CloseEngine") || n.equalsIgnoreCase("closeEngine"))
            return new String[]{"CloseEngine", "closeEngine"};
        return null;
    }
}
