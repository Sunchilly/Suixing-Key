package com.changan.carctrl;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

/**
 * 应用服务接口层。
 * 调用方传动作名与参数，dispatch(name, json) 返回 JSON 字符串。
 * 仅供本人车辆自用。
 */
public class ApiBridge {
    private static final String TAG = "ApiBridge";
    private static final String BASE = "https://incallapi.changan.com.cn";
    private static final String IOV = "https://m.iov.changan.com.cn";
    /** 车主云网关。应用凭证不写死在源码里：构建时由 local/keys/appkeys.json 注入 assets（不入库）。 */
    private static final String OSTSP = "https://ostsp.changan.com.cn";
    private static volatile String kAppId = "";
    private static volatile String kAppSecret = "";
    private static volatile String kRefreshClient = "";
    private static volatile boolean keysLoaded = false;
    private static final String SIGN_CHARS = "ABCDEFGHJKMNPQRSTWXYZabcdefhijkmnprstwxyz2345678";
    /** 缺少凭证时的统一提示（前端会直接显示）。 */
    public static final String MSG_NO_CREDS = "缺少应用凭证：请按 docs/构建说明.md 用 local/keys/appkeys.json 构建安装包";
    private static final String[] HEAD_KEYS = {
        "Accept", "vcs-app-id", "X-Requested-With", "response-form", "User-Agent"
    };
    private static final String[] HEAD_VALS = {
        "application/json, text/plain, */*", "inCall", "cn.com.changan.cvim", "json", "okhttp/4.12.0"
    };

    private final Context ctx;
    private final SharedPreferences sp;
    private final int netTimeoutMs;

    public ApiBridge(Context ctx) {
        this(ctx, 25000);
    }

    /** 小组件等后台场景使用更短超时，避免 PendingResult 被系统判定无响应。 */
    public ApiBridge(Context ctx, int timeoutMs) {
        this.ctx = ctx;
        this.netTimeoutMs = timeoutMs > 0 ? timeoutMs : 25000;
        this.sp = ctx.getSharedPreferences("carctrl", Context.MODE_PRIVATE);
        loadKeys(ctx);
        // 首次启动：把 assets/session_seed.json 里的登录态导入（token/carId/vin/pinCode 等）
        if (!sp.getBoolean("seeded", false)) {
            try {
                String seed = readAsset(ctx, "session_seed.json");
                JSONObject s = new JSONObject(seed);
                sp.edit()
                    .putString("token", s.optString("token", ""))
                    .putString("refresh", s.optString("refresh", ""))
                    .putString("phone", s.optString("phone", ""))
                    .putString("carId", s.optString("carId", ""))
                    .putString("vin", s.optString("vin", ""))
                    .putString("carName", s.optString("carName", ""))
                    .putString("pinCode", s.optString("pinCode", ""))
                    .putLong("expiresAt", s.optLong("expiresAt", 0))
                    .putString("cars", s.opt("cars") == null ? "" : s.opt("cars").toString())
                    .putString("funCode", s.opt("funCode") == null ? "" : s.opt("funCode").toString())
                    .putBoolean("seeded", true).apply();
            } catch (Exception e) {
                // 发布包故意不携带 session_seed.json；标记已处理，避免每次 new ApiBridge 都重复读 assets 抛异常
                Log.i(TAG, "seed import skipped: " + e.getMessage());
                sp.edit().putBoolean("seeded", true).apply();
            }
        }
    }

    private static String readAsset(Context ctx, String name) throws Exception {
        InputStream in = ctx.getAssets().open(name);
        try {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            // 不能用 in.available()：asset 流长度不可靠，会截断文件
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            try { in.close(); } catch (Exception ignored) { SxLog.quiet("ApiBridge", ignored); }
        }
    }

    /** 应用凭证（构建时注入 assets/appkeys.json），缺失时云端接口不可用。 */
    private static synchronized void loadKeys(Context ctx) {
        if (keysLoaded) return;
        keysLoaded = true;
        try {
            JSONObject o = new JSONObject(readAsset(ctx, "appkeys.json"));
            kAppId = o.optString("appId", "");
            kAppSecret = o.optString("appSecret", "");
            kRefreshClient = o.optString("refreshClient", "");
            if (kAppId.isEmpty() || kAppSecret.isEmpty()) {
                Log.w(TAG, MSG_NO_CREDS);
            }
        } catch (Exception e) {
            Log.w(TAG, MSG_NO_CREDS);
        }
    }

    // ---------- 会话 ----------
    private String token() { return sp.getString("token", ""); }
    private String carId() { return sp.getString("carId", ""); }
    private String pin() { return sp.getString("pinCode", ""); }

    private String withToken(String url) {
        try { return url.replace("TOKEN", enc(token())); }
        catch (Exception e) { return url.replace("TOKEN", token()); }
    }

    // ---------- HTTP ----------
    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s == null ? "" : s, "UTF-8");
    }

    private static String form(JSONObject o) throws Exception {
        StringBuilder sb = new StringBuilder();
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            Object v = o.opt(k);
            if (v == null || v == JSONObject.NULL) continue;
            if (sb.length() > 0) sb.append('&');
            sb.append(enc(k)).append('=').append(enc(String.valueOf(v)));
        }
        return sb.toString();
    }

    /** 返回解析后的 JSONObject；非 JSON 时包一层 {raw:...}；失败抛异常 */
    private JSONObject request(String url, String method, String body) throws Exception {
        return request(url, method, body, null);
    }

    /** 带附加请求头的重载（智能维保 m.iov 接口需要 X-VCS-User-Token / vcs-app-id / Request-Id） */
    private JSONObject request(String url, String method, String body, String[][] extra) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(netTimeoutMs);
        conn.setReadTimeout(netTimeoutMs);
        for (int i = 0; i < HEAD_KEYS.length; i++) conn.setRequestProperty(HEAD_KEYS[i], HEAD_VALS[i]);
        if (extra != null) for (String[] kv : extra) conn.setRequestProperty(kv[0], kv[1]);
        if (body != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            conn.setRequestProperty("Content-Length", String.valueOf(b.length));
            OutputStream os = conn.getOutputStream();
            os.write(b); os.flush(); os.close();
        }
        int code = conn.getResponseCode();
        InputStream in = code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream();
        String data = "";
        if (in != null) {
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            data = sb.toString();
        }
        conn.disconnect();
        try {
            return new JSONObject(data);
        } catch (Exception e) {
            return new JSONObject().put("raw", data);
        }
    }

    /**
     * OSTSP 签名请求：
     * sha256(appId&clientId&nonce&timestamp&排序参数&appSecret).toUpperCase()
     */
    private JSONObject signedRequest(String path, JSONObject data) throws Exception {
        TreeMap<String, String> sorted = new TreeMap<>();
        Iterator<String> it = data.keys();
        while (it.hasNext()) {
            String k = it.next();
            Object v = data.opt(k);
            if (v == null || v == JSONObject.NULL) continue;
            if (v instanceof Map || v instanceof org.json.JSONObject || v instanceof org.json.JSONArray) {
                sorted.put(k, v.toString());
            } else {
                sorted.put(k, String.valueOf(v));
            }
        }
        StringBuilder flat = new StringBuilder();
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            flat.append(e.getKey()).append('=').append(e.getValue()).append('&');
        }
        long ts = System.currentTimeMillis();
        StringBuilder nonce = new StringBuilder();
        SecureRandom rnd = new SecureRandom();
        for (int i = 0; i < 6; i++) nonce.append(SIGN_CHARS.charAt(rnd.nextInt(SIGN_CHARS.length())));
        String clientId = sp.getString("vin", "");
        if (clientId.isEmpty()) clientId = "123456";
        String raw = "appId=" + kAppId + "&clientId=" + clientId + "&nonce=" + nonce +
            "&timestamp=" + ts + "&" + flat + "appSecret=" + kAppSecret;
        byte[] md = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : md) hex.append(String.format("%02X", b & 0xff));
        String sign = hex.toString();

        HttpURLConnection conn = (HttpURLConnection) new URL(OSTSP + path).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(netTimeoutMs);
        conn.setReadTimeout(netTimeoutMs);
        for (int i = 0; i < HEAD_KEYS.length; i++) conn.setRequestProperty(HEAD_KEYS[i], HEAD_VALS[i]);
        conn.setRequestProperty("timestamp", String.valueOf(ts));
        conn.setRequestProperty("nonce", nonce.toString());
        conn.setRequestProperty("appid", kAppId);
        conn.setRequestProperty("clientId", clientId);
        conn.setRequestProperty("sign", sign);
        conn.setRequestProperty("Content-Type", "application/json");
        byte[] body = data.toString().getBytes(StandardCharsets.UTF_8);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Length", String.valueOf(body.length));
        OutputStream os = conn.getOutputStream();
        os.write(body); os.flush(); os.close();
        int code = conn.getResponseCode();
        InputStream in = code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream();
        String res = "";
        if (in != null) {
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            res = sb.toString();
        }
        conn.disconnect();
        try { return new JSONObject(res); }
        catch (Exception e) { return new JSONObject().put("raw", res); }
    }

    // ---------- RSA-OAEP(SHA-256, MGF1-SHA256) ----------
    private static String encryptCmd(JSONObject plain, String publicKeyBase64) throws Exception {
        String b64 = publicKeyBase64.replaceAll("\\s", "")
            .replace("-----BEGINPUBLICKEY-----", "").replace("-----ENDPUBLICKEY-----", "");
        byte[] der = Base64.getDecoder().decode(b64);
        PublicKey pub = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        Cipher c = Cipher.getInstance("RSA/ECB/OAEPPadding");
        OAEPParameterSpec spec = new OAEPParameterSpec("SHA-256", "MGF1",
            MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);
        c.init(Cipher.ENCRYPT_MODE, pub, spec);
        byte[] enc = c.doFinal(plain.toString().getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(enc);
    }

    // ---------- routes ----------
    /** token 快过期时自动刷新（失败不阻塞，交给后续接口/前端登录流程兜底） */
    private void ensureToken() {
        long exp = sp.getLong("expiresAt", 0);
        String rf = sp.getString("refresh", "");
        if (rf.isEmpty()) return;
        if (exp - System.currentTimeMillis() > 5 * 60 * 1000) return; // 还有 5 分钟以上
        try {
            String url = IOV + "/cac/api/v1/oauth2/refresh_token?client_id=" + kRefreshClient +
                "&refresh_token=" + enc(rf);
            JSONObject r = request(url, "GET", null);
            // 实际响应：{status_code:"0", message:"成功", access_token:"...", expires_in:3600, refresh_token:"..."}
            JSONObject d = r.optJSONObject("data");
            if (d == null) d = r; // 字段在顶层
            boolean ok = r.optString("status_code", "").equals("0")
                || r.optInt("code", -1) == 0;
            String nt = d.optString("access_token", "");
            if (ok && !nt.isEmpty()) {
                sp.edit().putString("token", nt)
                    .putString("refresh", d.optString("refresh_token", rf))
                    .putLong("expiresAt", System.currentTimeMillis() + d.optLong("expires_in", 3600) * 1000)
                    .apply();
                Log.i(TAG, "token refreshed");
            }
        } catch (Exception e) {
            Log.w(TAG, "token refresh failed, will rely on re-login", e);
        }
    }

    public String dispatch(String name, JSONObject p) {
        try {
            if (!name.equals("login") && !name.equals("loginAll") &&
                !name.equals("sendCode") && !name.equals("logout") && !name.equals("setPin") &&
                !name.equals("wylLogin") && !name.equals("wylInfo") && !name.startsWith("oa") &&
                !name.startsWith("ble")) {
                ensureToken();
            }
            switch (name) {
                // 蓝牙直连（CHANVK1 数字钥匙 + 纯 Java 协议栈）
                case "bleInit": return BleBridge.initKey(ctx).toString();
                case "bleImport": return BleBridge.importKey(ctx, p.optString("key", "")).toString();
                case "bleClear": return BleBridge.clearKey(ctx).toString();
                case "bleStatus": return BleBridge.status(ctx).toString();
                case "bleHasKey": return BleBridge.hasKey(ctx).toString();
                case "blePrepare": return BleBridge.prepare(ctx).toString();
                // 蓝牙扫描/连接是 Android 12+ 的运行时权限，必须由系统弹窗让用户点同意，
                // 之前只在设置里手动给才生效，进控车页要能自己拉起来
                case "blePerm": {
                    java.util.List<String> miss = com.changan.carctrl.ble.BlePermissions.missing(ctx);
                    if (!miss.isEmpty() && ctx instanceof android.app.Activity) {
                        try {
                            ((android.app.Activity) ctx).requestPermissions(
                                    miss.toArray(new String[0]), 3302);
                        } catch (Throwable ignored) { SxLog.quiet("ApiBridge", ignored); }
                    }
                    return new JSONObject().put("ok", miss.isEmpty()).put("missing", miss.size())
                            .put("msg", miss.isEmpty() ? "蓝牙权限已具备" : "已弹出蓝牙授权，请选择允许").toString();
                }
                case "bleDiag": return BleBridge.diag(ctx).toString();
                case "bleSelfTest": return BleBridge.selfTest(ctx).toString();
                case "bleExec": return BleBridge.exec(ctx, p.optString("cmd", p.optString("command", ""))).toString();
                case "bleCloudProvision": {
                    String gate = wylGate();
                    return (gate.isEmpty() ? BleBridge.cloudProvision(ctx)
                            : new JSONObject().put("ok", false).put("msg", gate)).toString();
                }
                case "bleEnsureKey": {
                    // 钥匙下载必须先过 wyl 令牌闸：过期就静默续期，续不上要明确提示重新登录，
                    // 绝不能拿控车 token 去撞 registerSdk（服务端会返回 10102 Get user info failed）。
                    boolean keyOk = false;
                    try {
                        com.changan.carctrl.key.DigitalKeyMaterial km =
                                new com.changan.carctrl.key.DigitalKeyRepository(ctx).get();
                        keyOk = !p.optBoolean("force", false) && km != null && km.isValid();
                    } catch (Throwable ignored) { SxLog.quiet("ApiBridge", ignored); }
                    if (!keyOk) {
                        String gate = wylGate();
                        if (!gate.isEmpty()) {
                            return new JSONObject().put("ok", false).put("needWylLogin", true)
                                    .put("msg", gate).toString();
                        }
                    }
                    return BleBridge.ensureKey(ctx, p.optBoolean("force", false)).toString();
                }
                case "bleAutoUnlock": return BleBridge.autoUnlock(ctx, p.optBoolean("enable", false)).toString();
                case "bleAutoLock": return BleBridge.autoLock(ctx, p.optBoolean("enable", false)).toString();
                case "bleAutoInterval": return BleBridge.setAutoInterval(ctx, p.optLong("seconds", 60)).toString();
                case "blePowerOpt": return PowerOpt.status(ctx).toString();
                case "blePowerOptRequest": return new JSONObject().put("ok", PowerOpt.requestIgnore(ctx)).toString();
                case "bleBgScan": return BleBridge.setBgScan(ctx, p.optBoolean("enable", true)).toString();
                case "openAutoStart": return BleBridge.openAutoStart(ctx).toString();
                case "bleSetMode": return BleBridge.setCtrlMode(ctx, p.optString("mode", "cloud")).toString();
                case "bleBindMac": return BleBridge.bindMac(ctx, p.optString("mac", "")).toString();
                case "blePairedDevices": return BleBridge.pairedDevices(ctx).toString();
            case "bleScanOnce": return BleBridge.scanOnce(ctx).toString();
                case "bleClearMac": return BleBridge.clearMac(ctx).toString();
                case "bleAutoBind": return BleBridge.startAutoBind(ctx).toString();
                case "bleCloudProbe": return cloudBleProbe().toString();
                // 长效连接状态：链路是否在、RSSI、连接/断开次数、最近事件（诊断用）
                case "bleLink": return com.changan.carctrl.ble.NearUnlockService.linkStatus(ctx).toString();
            case "v2Status": return V2Bridge.status(ctx).toString();
            case "v2Provision": return V2Bridge.provision(ctx).toString();
            case "v2Presence": return V2Bridge.presence(ctx, p.optBoolean("enable", false)).toString();
            case "v2Clear": return V2Bridge.clear(ctx).toString();
            // 车况统一入口：本地有开放平台凭证就先读它，没有就走原厂 app2
            case "statusSmart": return statusSmart(p).toString();
            // 开放平台网关（扫码 OAuth 凭证直连）：车况 / 控车
            case "oaStatus": return openApiStatus().toString();
            case "oaControl": return openApiControl(p.optString("cmd", "")).toString();
            case "oaTokenInfo": {
                // 登录态以账号态凭证为准；开放平台凭证只作为历史兼容字段回带
                String qt = sp.getString("qr_token", ""), qs = sp.getString("qr_secret", "");
                String at = sp.getString("token", "");
                // 账号 id 可能落在三处：短信登录/车辆列表写 userId、钥匙通道写 wyl_uid、扫码登录写 qr_uid
                String uid = sp.getString("userId", "");
                if (uid.isEmpty()) uid = sp.getString("wyl_uid", "");
                if (uid.isEmpty()) uid = sp.getString("qr_uid", "");
                if (uid.isEmpty()) uid = sp.getString("car_belong", "");
                Log.i(TAG, "tokenInfo uidLen=" + uid.length());
                String ph = sp.getString("phone", "");
                if (ph.length() >= 7) ph = ph.substring(0, 3) + "****" + ph.substring(ph.length() - 4);
                return new JSONObject().put("hasToken", !at.isEmpty() || !qt.isEmpty())
                        .put("hasAccount", !at.isEmpty()).put("hasQr", !qt.isEmpty())
                        .put("hasSecret", !qs.isEmpty())
                        .put("uid", uid).put("phone", ph)
                        .put("expiresAt", sp.getLong("expiresAt", sp.getLong("qr_expiresAt", 0L))).toString();
            }
            case "oaRepairUid": {
                // 账号 id 可能没随登录一起下发：从车辆列表补一次，拿到就落到本地
                String got = sp.getString("userId", "");
                if (got.isEmpty()) {
                    try { cars(); } catch (Throwable e) { SxLog.quiet("ApiBridge", e); }
                    got = sp.getString("userId", "");
                }
                Log.i(TAG, "repairUid uidLen=" + got.length());
                return new JSONObject().put("ok", !got.isEmpty()).put("uidLen", got.length()).toString();
            }
            case "dkDump": {
                JSONObject o = new JSONObject();
                for (int i = 0; i < 90; i++) {
                    try {
                        String s = io.github.aw1y2z.changan.data.DkCore.INSTANCE.str(i);
                        o.put("s" + i, s == null ? "" : s);
                        Log.i("dkDump", i + " => " + s);
                    } catch (Throwable ignored) { SxLog.quiet("ApiBridge", ignored); }
                }
                return o.toString();
            }
            case "appInfo": {
                // 版本号以 APK 为准，前端不再写死，避免显示与实际包不一致
                String vn = "";
                long vc = 0;
                try {
                    android.content.pm.PackageInfo pi = ctx.getPackageManager()
                            .getPackageInfo(ctx.getPackageName(), 0);
                    vn = pi.versionName == null ? "" : pi.versionName;
                    vc = android.os.Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
                } catch (Throwable ignored) { SxLog.quiet("ApiBridge", ignored); }
                return new JSONObject().put("ok", true).put("versionName", vn).put("versionCode", vc).toString();
            }
                // WiFi 省电判据需要定位权限才能读到 WiFi 信号强度（Android 12+ 限制）
                case "wifiPerm": {
                    boolean granted = ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                            == android.content.pm.PackageManager.PERMISSION_GRANTED;
                    if (!granted && ctx instanceof android.app.Activity) {
                        try {
                            ((android.app.Activity) ctx).requestPermissions(
                                    new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION}, 3301);
                        } catch (Throwable ignored) { SxLog.quiet("ApiBridge", ignored); }
                    }
                    return new JSONObject().put("ok", true).put("granted", granted)
                            .put("msg", granted ? "定位权限已具备，WiFi 省电判据可用（系统定位也需开启）"
                                    : "已弹出定位授权，请选择「仅在使用中允许」；授权后连 WiFi 才会暂停探测").toString();
                }
                case "debugGet": return new JSONObject()
                        .put("ok", true)
                        .put("debug", ctx.getSharedPreferences("carctrl", Context.MODE_PRIVATE)
                                .getBoolean("debug_mode", false)).toString();
                case "debugSet": {
                    boolean on = p.optBoolean("on", false);
                    ctx.getSharedPreferences("carctrl", Context.MODE_PRIVATE).edit()
                            .putBoolean("debug_mode", on).apply();
                    SxLog.setVerbose(on);
                    return new JSONObject().put("ok", true).put("debug", on)
                            .put("msg", on ? "调试模式已开启（adb 诊断入口可用，用完记得关闭）"
                                    : "调试模式已关闭（诊断入口全部忽略）").toString();
                }
                case "control": return controlSmart(p).toString();
                case "state": return state().toString();
                case "sendCode": return sendCode(p).toString();
                case "login": return login(p).toString();
                case "loginAll": return loginAll(p).toString();
                case "cyProvision": {
                    // 走完整链路：对账 → 无可认领则申请（按车主全量授权位提交）→ 轮询下载 → 本地导入。
                    // 之前这里只调 CyWallCloud.provision（只会认领已有钥匙），云端没钥匙时永远 downloadIds=0。
                    String gate = wylGate();
                    return (gate.isEmpty() ? BleBridge.cloudProvision(ctx)
                            : new JSONObject().put("ok", false).put("msg", gate)).toString();
                }
                case "wylLogin":
                    return wylLogin(p.optString("phone", sp.getString("phone", "")),
                            p.optString("code", "")).toString();
                case "wylInfo": {
                    String xt = sp.getString("wyl_token", "");
                    return new JSONObject().put("hasToken", !xt.isEmpty()).put("len", xt.length())
                            .put("expireAt", sp.getLong("wyl_exp", 0L)).toString();
                }
                case "logout": return logout().toString();
                case "cars": return cars().toString();
                case "status": return statusSmart(p).toString();
                case "capabilities": return capabilities().toString();
                case "exec": return controlSmart(p).toString();
                case "driving": return driving(p).toString();
                case "trajectory": return trajectory(p).toString();
                case "photos": return photos(p).toString();
                case "carcheck": return carcheck(p).toString();
                case "maintInfo": return maintInfo(p).toString();
                case "setCar": return setCar(p).toString();
                case "setPin": return setPin(p).toString();
                default:
                    return new JSONObject().put("error", "unknown api: " + name).toString();
            }
        } catch (Exception e) {
            Log.e(TAG, "api " + name + " failed", e);
            try { return new JSONObject().put("error", e.getMessage() == null ? "error" : e.getMessage()).toString(); }
            catch (Exception ignore) { return "{\"error\":\"error\"}"; }
        }
    }

    private JSONObject state() {
        JSONObject o = new JSONObject();
        try {
            o.put("loggedIn", !token().isEmpty());
            o.put("phone", sp.getString("phone", ""));
            o.put("carId", carId());
            o.put("vin", sp.getString("vin", ""));
            o.put("carName", sp.getString("carName", ""));
            o.put("pinSet", !pin().isEmpty());
            o.put("expiresAt", sp.getLong("expiresAt", 0));
            String vin = sp.getString("vin", "");
            o.put("vin", vin);
            // 服务端按 VIN/配置码下发 funCode：优先取当前 VIN 专属缓存，避免多车串配置
            String fc = sp.getString("funCode", "");
            if (!vin.isEmpty()) {
                String perVin = sp.getString("funCode_" + vin, "");
                if (!perVin.isEmpty()) fc = perVin;
            }
            o.put("funCode", fc.isEmpty() ? JSONObject.NULL : new JSONObject(fc));
            String cars = sp.getString("cars", "");
            o.put("cars", cars.isEmpty() ? JSONObject.NULL : new JSONObject(cars));
        } catch (Exception e) { Log.e(TAG, "state", e); }
        return o;
    }

    private JSONObject sendCode(JSONObject p) throws Exception {
        JSONObject f = new JSONObject().put("phone", p.optString("phone", ""));
        return request(BASE + "/api/sms/sendAuthcode", "POST", form(f));
    }

    /** 腕有引力车控登录（v2）：返回 data.token，CyWall registerSdk 认这个 token。 */
    private JSONObject wylLogin(String phone, String code) throws Exception {
        JSONObject f = new JSONObject()
            .put("phone", phone)
            .put("verifyCode", code)
            .put("needToken", "false")
            .put("isNev", "0")
            .put("type", "0");
        String[][] hdr = new String[][]{
            {"vcs-app-id", "inCall"},
            {"charset", "utf-8"},
            {"User-Agent", "okhttp/4.12.0"}
        };
        JSONObject r = request(BASE + "/app2/api/v2/user/login", "POST", form(f), hdr);
        JSONObject out = new JSONObject().put("code", r.optInt("code", -1)).put("msg", r.optString("msg", ""));
        JSONObject d = r.optJSONObject("data");
        if (r.optInt("code", -1) == 0 && d != null) {
            String tk = d.optString("token", "");
            out.put("tokenLen", tk.length());
            if (!tk.isEmpty()) {
                long exp = d.optLong("expiresIn", d.optLong("expires_in", 3600));
                sp.edit()
                    .putString("wyl_token", tk)
                    .putString("wyl_refresh", d.optString("refreshToken", ""))
                    .putString("wyl_uid", d.optString("userId", ""))
                    .putLong("wyl_exp", System.currentTimeMillis() + exp * 1000L)
                    .apply();
                out.put("ok", true);
            }
        } else {
            out.put("ok", false).put("raw", r.toString());
        }
        Log.i(TAG, "wylLogin => " + out);
        return out;
    }

    /** 钥匙通道 token 是否可用（快过期时先试 refresh）；不可用时返回给用户看的原因，可用返回空串。 */
    private String wylGate() {
        String tk = sp.getString("wyl_token", "");
        long exp = sp.getLong("wyl_exp", 0L);
        long now = System.currentTimeMillis();
        if (tk != null && !tk.isEmpty() && exp - now > 5 * 60 * 1000L) return "";   // 常态登录：有效期内直接复用
        String rf = sp.getString("wyl_refresh", "");
        if (rf != null && !rf.isEmpty() && refreshWyl(rf)) return "";               // 有 refresh 就静默续期
        // 兜底：只要本地有 token 就先交给服务端判，不把已经登录过的用户再推回登录页
        if (tk != null && !tk.isEmpty()) return "";
        // 钥匙通道没 logged in 时不再拦人：账号态已登录就直接拿它去申请，失败由服务端给出真实原因
        if (!sp.getString("token", "").isEmpty()) return "";
        return "登录已失效：请重新登录后再申请蓝牙钥匙";
    }

    /** 用 wyl_refresh 走 OAuth 刷新，续期成功则覆盖本地 token（跟车况通道同一套刷新网关）。 */
    private boolean refreshWyl(String rf) {
        try {
            String url = IOV + "/cac/api/v1/oauth2/refresh_token?client_id=" + kRefreshClient
                    + "&refresh_token=" + enc(rf);
            JSONObject r = request(url, "GET", null);
            JSONObject d = r.optJSONObject("data");
            if (d == null) d = r;
            boolean ok = r.optString("status_code", "").equals("0") || r.optInt("code", -1) == 0;
            String nt = d.optString("access_token", "");
            if (!ok || nt.isEmpty()) return false;
            sp.edit().putString("wyl_token", nt)
                    .putString("wyl_refresh", d.optString("refresh_token", rf))
                    .putLong("wyl_exp", System.currentTimeMillis() + d.optLong("expires_in", 3600) * 1000L)
                    .apply();
            Log.i(TAG, "wyl token refreshed");
            return true;
        } catch (Exception e) {
            Log.w(TAG, "wyl refresh failed", e);
            return false;
        }
    }

    /**
     * 一次验证码登录两条通道，并行提交。
     * 后端对验证码是一次性消费，串行跑必然只有第一条成功、第二条被判过期，用户就会遇到
     * 「已登录但点更新钥匙又要重新登录」。改成两条同时发出，谁先到都能各自落盘。
     */
    private JSONObject loginAll(JSONObject p) throws Exception {
        final String phone = p.optString("phone", ""), code = p.optString("code", "");
        JSONObject app2 = null, wyl = null;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Future<JSONObject> fa = pool.submit(new java.util.concurrent.Callable<JSONObject>() {
                public JSONObject call() throws Exception {
                    try { return login(new JSONObject().put("phone", phone).put("code", code)); }
                    catch (Exception e) { return new JSONObject().put("ok", false).put("error", String.valueOf(e.getMessage())); }
                }
            });
            java.util.concurrent.Future<JSONObject> fw = pool.submit(new java.util.concurrent.Callable<JSONObject>() {
                public JSONObject call() throws Exception {
                    try { return wylLogin(phone, code); }
                    catch (Exception e) { return new JSONObject().put("ok", false).put("error", String.valueOf(e.getMessage())); }
                }
            });
            try { app2 = fa.get(25, java.util.concurrent.TimeUnit.SECONDS); }
            catch (Exception e) { app2 = new JSONObject().put("ok", false).put("error", "车况通道超时"); }
            try { wyl = fw.get(25, java.util.concurrent.TimeUnit.SECONDS); }
            catch (Exception e) { wyl = new JSONObject().put("ok", false).put("error", "钥匙通道超时"); }
        } finally {
            pool.shutdownNow();
        }
        boolean app2Ok = app2 != null && app2.optInt("code", -1) == 0;
        boolean wylOk = wyl != null && wyl.optBoolean("ok", false);
        JSONObject out = new JSONObject()
            .put("ok", app2Ok || wylOk)
            .put("app2Ok", app2Ok).put("wylOk", wylOk)
            .put("app2Code", app2 == null ? -1 : app2.optInt("code", -1))
            .put("wylCode", wyl == null ? -1 : wyl.optInt("code", -1));
        if (!app2Ok && !wylOk) {
            out.put("msg", "验证码校验失败或已过期，请重新获取");
        } else if (!wylOk) {
            out.put("msg", "已登录：车况/控车可用，钥匙申请复用该登录态");
        } else if (!app2Ok) {
            out.put("msg", "车况通道未登录；钥匙通道已登录");
        }
        if (app2 != null) out.put("cars", app2.opt("cars"));
        Log.i(TAG, "loginAll => app2=" + app2Ok + " wyl=" + wylOk);
        return out;
    }

    private JSONObject login(JSONObject p) throws Exception {        JSONObject f = new JSONObject()
            .put("mobile", p.optString("phone", ""))
            .put("vercode", p.optString("code", ""));
        JSONObject r = request(BASE + "/app2/api/oauth2login/token/stageOne", "POST", form(f));
        if (r.optInt("code", -1) == 0 && r.opt("data") instanceof JSONObject) {
            JSONObject d = r.getJSONObject("data");
            android.content.SharedPreferences.Editor ed = sp.edit()
                .putString("token", d.optString("access_token", ""))
                .putString("refresh", d.optString("refresh_token", ""))
                .putString("phone", p.optString("phone", ""))
                // 账号态登录一旦建立，就把过去遗留的开放平台凭证清空，车况/控车统一走这条通道
                .putString("qr_token", "").putString("qr_secret", "")
                .putLong("expiresAt", System.currentTimeMillis() + d.optLong("expires_in", 7200) * 1000);
            if (!d.optString("pinCode", "").isEmpty()) ed.putString("pinCode", d.optString("pinCode", ""));
            String uid = d.optString("userId", d.optString("user_id", ""));
            if (!uid.isEmpty()) ed.putString("userId", uid);
            ed.apply();
            try {
                JSONObject cars = cars();
                r.put("cars", cars.opt("data"));
            } catch (Exception ignore) { SxLog.quiet("ApiBridge", ignore); }
        }
        return r;
    }

    private JSONObject openApiStatus() throws Exception {
        JSONObject o = new JSONObject();
        String cid = carId();
        if (cid.isEmpty()) return o.put("ok", false).put("error", "缺少 carId");
        try {
            JSONObject r = new com.changan.carctrl.cloud.OpenApi(ctx).statusNormalized(cid);
            o.put("ok", r.optInt("code", -1) == 0);
            o.put("carId", cid);
            o.put("carStatus", r.opt("carStatus"));
            o.put("raw", r);
        } catch (com.changan.carctrl.cloud.OpenApi.AuthExpired e) {
            o.put("ok", false).put("authExpired", true).put("error", e.getMessage());
        } catch (Exception e) {
            Log.e(TAG, "oaStatus", e);
            o.put("ok", false).put("error", String.valueOf(e.getMessage()));
        }
        return o;
    }

    private JSONObject openApiControl(String cmd) throws Exception {
        JSONObject o = new JSONObject();
        String[] c = com.changan.carctrl.cloud.OpenApi.cmdOf(cmd);
        if (c == null) return o.put("ok", false).put("error", "未知指令：" + cmd);
        String cid = carId();
        if (cid.isEmpty()) return o.put("ok", false).put("error", "缺少 carId");
        try {
            JSONObject r = new com.changan.carctrl.cloud.OpenApi(ctx).control(cid, c[0], c[1], null);
            o.put("cmd", cmd).put("carId", cid).put("resp", r);
            o.put("ok", r.optBoolean("ok", false));
            o.put("status", r.optString("status", ""));
            if (r.has("msg")) o.put("msg", r.optString("msg", ""));
            if (r.has("send")) o.put("send", r.opt("send"));
        } catch (com.changan.carctrl.cloud.OpenApi.AuthExpired e) {
            o.put("ok", false).put("authExpired", true).put("error", e.getMessage());
        } catch (Exception e) {
            Log.e(TAG, "oaControl", e);
            o.put("ok", false).put("error", String.valueOf(e.getMessage()));
        }
        return o;
    }

    private JSONObject logout() throws Exception {
        // 保留控车通道偏好：退出登录不应把用户选好的「蓝牙钥匙/云端」通道悄悄改回云端
        String mode = sp.getString("ctrl_mode", "cloud");
        sp.edit().clear().putBoolean("seeded", true).putString("ctrl_mode", mode).apply();
        return new JSONObject().put("ok", true);
    }

    private JSONObject cars() throws Exception {
        JSONObject r = request(withToken(BASE + "/app2/api/user/cars?type=0&token=TOKEN"), "GET", null);
        JSONArray arr = r.optJSONArray("data");
        if (arr != null && arr.length() > 0) {
            // 昵称来自云端车辆列表，每位用户不同；多车时优先匹配当前 carId，避免取错昵称
            String cid = carId();
            JSONObject c = arr.optJSONObject(0);
            if (c == null) c = new JSONObject();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("carId", o.optString("id", ""));
                if (!cid.isEmpty() && cid.equals(id)) { c = o; break; }
            }
            String nick = firstNonEmpty(c, "carName", "nickName", "nickname", "vehicleName");
            String uid = firstNonEmpty(c, "userId", "user_id", "ownerId", "memberId", "memberUserId", "uid");
            if (uid.isEmpty()) uid = firstNonEmpty(r, "userId", "user_id", "ownerId", "memberId", "uid");
            if (uid.isEmpty()) {
                String bg = firstNonEmpty(c, "belong");
                if (bg.length() >= 6 && bg.matches("[0-9]+")) uid = bg;
            }
            if (!uid.isEmpty()) sp.edit().putString("userId", uid).apply();
            SharedPreferences.Editor ed = sp.edit()
                .putString("carId", cid.isEmpty() ? c.optString("carId", c.optString("id", "")) : cid);
            String curVin = sp.getString("vin", "");
            if (curVin.isEmpty()) {
                curVin = c.optString("vin", "");
                if (!curVin.isEmpty()) ed.putString("vin", curVin);
            }
            if (!nick.isEmpty()) ed.putString("carName", nick);
            // 服务端按 VIN/配置码下发 funCode：为每辆车单独缓存，切车/配置变更后按 VIN 取用
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String v = o.optString("vin", "");
                String f = funCodeOf(o);
                if (!v.isEmpty() && !f.isEmpty()) ed.putString("funCode_" + v, f);
            }
            String curFc = funCodeOf(c);
            if (!curFc.isEmpty()) ed.putString("funCode", curFc);
            ed.apply();
            sp.edit().putString("cars", r.toString()).apply();
        }
        return r;
    }

    /** 从车辆对象提取 funCode 字符串（服务端可能返回 JSON 字符串或对象） */
    private static String funCodeOf(JSONObject o) {
        if (o == null) return "";
        Object fc = o.opt("funCode");
        if (fc instanceof String) return (String) fc;
        if (fc instanceof JSONObject) return fc.toString();
        return "";
    }

    private JSONObject status(JSONObject p) throws Exception {
        String cid = p.optString("carId", "");
        if (!cid.isEmpty()) { sp.edit().putString("carId", cid).apply(); }
        if (carId().isEmpty()) throw new Exception("未获取到车辆 carId，请重新登录");
        String q = "/appserver/api/index/getCarData?carId=" + enc(carId()) +
            "&loading=false&ErrorAutoProjectile=false&token=TOKEN";
        JSONObject r = request(withToken(BASE + q), "POST", "");
        Object node = r.opt("data");
        JSONObject out = new JSONObject();
        out.put("code", r.opt("code"));
        out.put("msg", r.opt("msg"));
        JSONObject car;
        if (node instanceof String) {
            try { car = new JSONObject((String) node); }
            catch (Exception e) { car = new JSONObject(); }
        } else if (node instanceof JSONObject) {
            car = (JSONObject) node;
        } else {
            car = new JSONObject();
        }
        out.put("carStatus", car);
        // App 前台拉到车况后同步到桌面卡片缓存并刷新，保证桌面与 App 内数据一致
        if (car.length() > 0) {
            // 车况里带 carName（用户自定义昵称，每人不同），同步给桌面卡片标题
            String nick = firstNonEmpty(car, "carName", "nickName", "nickname");
            if (!nick.isEmpty() && !nick.equals(sp.getString("carName", "")))
                sp.edit().putString("carName", nick).apply();
            try { WidgetProvider.syncFromApp(ctx, car); } catch (Exception ignore) { SxLog.quiet("ApiBridge", ignore); }
        }
        return out;
    }

    /** 车况是否已落锁：统一委托 CarState.locked，避免多处实现漂移。 */
    private static boolean carLocked(JSONObject car) {
        return com.changan.carctrl.CarState.locked(car);
    }

    private static String firstNonEmpty(JSONObject o, String... keys) {
        for (String k : keys) {
            Object v = o.opt(k);
            if (v != null && v != JSONObject.NULL) {
                String s = String.valueOf(v).trim();
                if (!s.isEmpty() && !"null".equalsIgnoreCase(s)) return s;
            }
        }
        return "";
    }

    private JSONObject capabilities() throws Exception {
        JSONObject out = new JSONObject();
        if (token().isEmpty() || carId().isEmpty()) { out.put("cmds", new JSONArray()); return out; }
        JSONObject f = new JSONObject().put("token", token()).put("carId", carId()).put("isNev", "0");
        JSONObject r = request(BASE + "/api/car/getControlInfo", "POST", form(f));
        final JSONArray cmds = new JSONArray();
        // 该接口 data 可能是 JSON 对象/数组，也可能是 JSON 字符串（与 getCarData 一致），统一解析后再遍历
        Object d = r.opt("data");
        if (d instanceof String) {
            String ds = ((String) d).trim();
            if (ds.startsWith("[")) {
                try { d = new JSONArray(ds); } catch (Exception ignore) { SxLog.quiet("ApiBridge", ignore); }
            } else if (ds.startsWith("{")) {
                try { d = new JSONObject(ds); } catch (Exception ignore) { SxLog.quiet("ApiBridge", ignore); }
            }
        }
        walk(d, cmds);
        out.put("code", r.opt("code"));
        out.put("msg", r.opt("msg"));
        out.put("cmds", cmds);
        return out;
    }

    private static void walk(Object o, JSONArray cmds) {
        if (o instanceof JSONObject) {
            Iterator<String> it = ((JSONObject) o).keys();
            while (it.hasNext()) {
                String k = it.next();
                Object v = ((JSONObject) o).opt(k);
                if (k.toLowerCase().matches(".*(cmd|command|action|code).*") && v instanceof String) {
                    if (!cmds.toString().contains((String) v)) cmds.put(v);
                } else walk(v, cmds);
            }
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) walk(a.opt(i), cmds);
        }
    }

    /**
     * 车况统一入口：有扫码授权先读开放平台；结构不认识或失败才回退原厂 app2（原逻辑不动）。
     * 这样只扫码、没做短信登录的用户也能看车况；字段不认识时不会把页面刷成空白。
     */
    private JSONObject statusSmart(JSONObject p) throws Exception {
        if (!sp.getString("qr_token", "").isEmpty()) {
            String cid = p.optString("carId", carId());
            if (!cid.isEmpty()) {
                try {
                    JSONObject r = new com.changan.carctrl.cloud.OpenApi(ctx).statusNormalized(cid);
                    JSONObject car = r.optJSONObject("carStatus");
                    if (r.optInt("code", -1) == 0 && car != null && car.length() > 0 && looksLikeCarState(car)) {
                        JSONObject out = new JSONObject()
                            .put("ok", true)
                            .put("code", 0).put("msg", "").put("carStatus", car).put("src", "openapi");
                        String nick = firstNonEmpty(car, "carName", "nickName", "nickname");
                        if (!nick.isEmpty() && !nick.equals(sp.getString("carName", "")))
                            sp.edit().putString("carName", nick).apply();
                        try { WidgetProvider.syncFromApp(ctx, car); } catch (Exception ignore) { SxLog.quiet("ApiBridge", ignore); }
                        return out;
                    }
                    Log.i(TAG, "开放平台车况结构未识别，回退 app2");
                } catch (Exception e) {
                    Log.w(TAG, "开放平台车况失败，回退 app2：" + e.getMessage());
                }
            }
        }
        JSONObject out = status(p);
        out.put("src", "app2");
        // 车况页以 ok 判定成败，账号态通道这里补齐，避免有数据仍被判失败
        JSONObject car = out.optJSONObject("carStatus");
        boolean good = car != null && car.length() > 0
                && (out.opt("code") == null || out.optInt("code", -1) == 0);
        out.put("ok", good);
        if (!good) {
            out.put("error", out.optString("msg", "").isEmpty() ? "云端未返回车况" : out.optString("msg"));
        }
        Log.i(TAG, "statusSmart app2 => code=" + out.opt("code") + " carLen=" + (car == null ? 0 : car.length())
                + " ok=" + good);
        return out;
    }

    /** 开放平台车况里是否含我们认识的锁/发动机/车速/门锁字段：不认识就不切源，避免空白页。 */
    private static boolean looksLikeCarState(JSONObject car) {
        String[] keys = {"lockedStatus", "lockStatus", "doorLockStatus", "centralLockStatus",
                "fireStatus", "engineStatus", "vehicleSpeed", "driverDoorLock",
                "batteryVoltage", "totalMileage"};
        for (String k : keys) {
            if (!com.changan.carctrl.CarState.str(car, k).isEmpty()) return true;
        }
        return false;
    }

    /**
     * 控车统一入口：有扫码授权就走开放平台（不需要控车码、不需要短信 token）；
     * 开放平台没下发成功才回退原厂 app2 通道（带控车码那条）。
     * 关键：只要开放平台已返回 taskId（指令已下发），绝不回退，避免同一指令下发两次。
     */
    private JSONObject controlSmart(JSONObject p) throws Exception {
        String cmd = p.optString("cmd", p.optString("type", ""));
        // 通道偏好为蓝牙、且该指令支持 BLE 直连时，先走蓝牙钥匙下发。
        // 失败不静默改走云端（那会让用户在不知情下把指令发到网上），而是把失败原因交回页面，
        // 由用户自己决定要不要切到「云端」通道重试；需要自动降级的调用方显式传 allowCloudFallback=true。
        if ("ble".equalsIgnoreCase(sp.getString("ctrl_mode", "cloud"))
                && com.changan.carctrl.ble.BleEngine.Command.from(cmd) != null) {
            JSONObject br = BleBridge.exec(ctx, cmd);
            br.put("channel", "ble");
            if (br.optBoolean("ok", false)) return br;
            if (!p.optBoolean("allowCloudFallback", false)) {
                br.put("msg", "蓝牙下发未完成：" + br.optString("msg", "车辆未确认")
                        + "（未自动改用云端，可切到「云端」通道后重试）");
                return br;
            }
            Log.w(TAG, "蓝牙下发未完成，调用方允许降级走云端：" + br.optString("msg", ""));
        }
        if (!sp.getString("qr_token", "").isEmpty() && !cmd.isEmpty()
                && com.changan.carctrl.cloud.OpenApi.cmdOf(cmd) != null) {
            JSONObject oa = openApiControl(cmd);
            if (oa.optBoolean("ok", false)) return oa.put("channel", "openapi");
            JSONObject resp = oa.optJSONObject("resp");
            boolean dispatched = resp != null && !resp.optString("taskId", "").isEmpty();
            if (dispatched) return oa.put("channel", "openapi");   // 已下发：不二次下发
            Log.w(TAG, "开放平台未下发，回退原厂通道：" + oa.optString("error", oa.optString("msg", "")));
        }
        JSONObject out = exec(p);
        out.put("channel", "app2");
        return out;
    }

    private JSONObject exec(JSONObject p) throws Exception {
        String tk = token();
        String cid = p.optString("carId", "");
        if (cid.trim().isEmpty()) cid = carId();
        if (tk.isEmpty() || cid.isEmpty()) throw new Exception("请先登录并选择车辆");

        // 自动上锁专用安全闸：下发前再读一次实时车况，已落锁则直接跳过，绝不重复下发。
        // 仅当调用方显式传 skipIfLocked=true（离车自动上锁）时生效，不影响手动闭锁与小组件。
        if (p.optBoolean("skipIfLocked", false) && "LockDoor".equals(p.optString("cmd", ""))) {
            try {
                JSONObject st = status(new JSONObject());
                JSONObject car = st.optJSONObject("carStatus");
                if (car != null && carLocked(car)) {
                    Log.i(TAG, "skip auto LockDoor: already locked");
                    return new JSONObject().put("ok", true).put("skipped", true)
                        .put("msg", "车辆已落锁，跳过自动上锁下发");
                }
            } catch (Exception e) {
                Log.w(TAG, "pre-lock car status check failed, will proceed", e);
            }
        }

        // 1. pinVerifyCode
        JSONObject pv = request(BASE + "/app2/api/control/createPinVerifyCode", "POST",
            form(new JSONObject().put("token", tk)));
        if (pv.optInt("code", -1) != 0) throw new Exception("获取控车码失败：" + pv.optString("msg", "未知"));
        String pinVerifyCode = String.valueOf(pv.opt("data"));

        // 2. RSA 公钥
        JSONObject kr = request(BASE + "/app2/api/v2/security/key?carId=" + enc(cid) +
            "&moblie=&token=" + enc(tk), "GET", null);
        if (kr.optInt("code", -1) != 0) throw new Exception("获取密钥失败：" + kr.optString("msg", "未知"));
        Object kd = kr.opt("data");
        String pubB64;
        if (kd instanceof String) pubB64 = (String) kd;
        else if (kd instanceof JSONObject) {
            JSONObject ko = (JSONObject) kd;
            pubB64 = ko.optString("publicKey", ko.optString("key", ""));
        } else pubB64 = "";

        // 3. 加密（前端 pin 为空时回退到本机保存的控车码）
        String pinInput = p.optString("pin", "").trim();
        if (pinInput.isEmpty()) pinInput = pin().trim();
        JSONObject plain = new JSONObject()
            .put("pinVerifyCode", pinVerifyCode)
            .put("cmd", p.optString("cmd", ""))
            .put("type", p.optString("cmd", ""))
            .put("pin", pinInput)
            .put("wifiPassword", "");
        String s = encryptCmd(plain, pubB64);

        // 4. 执行（空调等指令附带额外参数，官方 App 以 &key=value 拼在 URL 上）
        JSONObject exf = new JSONObject().put("carId", cid).put("token", tk)
            .put("isNev", "0").put("s", s);
        JSONObject extra = p.optJSONObject("params");
        if (extra != null) {
            Iterator<String> eit = extra.keys();
            while (eit.hasNext()) {
                String k = eit.next();
                Object v = extra.opt(k);
                if (v != null && v != JSONObject.NULL && !"".equals(String.valueOf(v))) {
                    exf.put(k, String.valueOf(v));
                }
            }
        }
        android.util.Log.i("CarCtrlApi", "exec cmd=" + p.optString("cmd", "") + " params=" + (p.optJSONObject("params") == null ? "{}" : p.optJSONObject("params").toString()));
        JSONObject ex = request(BASE + "/app2/api/v3/control/execute?" + form(exf), "POST", "");
        if (ex.optInt("code", -1) != 0) throw new Exception("指令下发失败：" + ex.optString("msg", "未知"));
        Object exd = ex.opt("data");
        String taskId = null;
        if (exd instanceof JSONObject) {
            JSONObject eo = (JSONObject) exd;
            taskId = eo.optString("taskId", eo.optString("id", null));
        }

        if (taskId == null) return new JSONObject().put("ok", true).put("msg", "已下发").put("taskId", JSONObject.NULL);

        // 5. 轮询（总预算 25 秒：40 轮 × 500ms 只是上限，不能因为网络慢就无限拖）
        long pollDeadline = System.currentTimeMillis() + 25000L;
        for (int i = 0; i < 40 && System.currentTimeMillis() < pollDeadline; i++) {
            Thread.sleep(500);
            JSONObject chk = request(BASE + "/api/car/getControlInfo", "POST",
                form(new JSONObject().put("token", tk).put("carId", cid)
                    .put("id", taskId).put("isNev", "0")));
            Object d = chk.opt("data");
            if (d instanceof JSONObject) {
                JSONObject dd = (JSONObject) d;
                String hs = dd.optString("handleStatus", "");
                if ("Completed".equals(hs)) {
                    String desc = dd.optString("handleStatusDesc", "");
                    return new JSONObject().put("ok", true).put("msg", desc.isEmpty() ? "执行成功" : desc).put("desc", desc);
                }
                if ("Failed".equals(hs) || "Timeout".equals(hs)) {
                    String desc = dd.optString("handleStatusDesc", "");
                    throw new Exception(desc.isEmpty() ? ("Timeout".equals(hs) ? "车辆未响应" : "执行失败") : "执行失败：" + desc);
                }
            }
        }
        return new JSONObject().put("ok", true).put("timeout", true)
            .put("msg", "车辆未在 20 秒内响应（可能处于休眠或信号弱）").put("taskId", taskId);
    }

    /** 行驶记录（GET，必须带 startDate；按天汇总里程） */
    private JSONObject driving(JSONObject p) throws Exception {
        if (carId().isEmpty()) throw new Exception("未获取到车辆 carId，请重新登录");
        String sd = p.optString("startDate", "");
        String ed = p.optString("endDate", sd);
        String q = "/app2/api/driving?carId=" + enc(carId()) + "&token=TOKEN&startDate=" + enc(sd) + "&endDate=" + enc(ed);
        JSONObject r = request(withToken(BASE + q), "GET", null);
        JSONArray arr = r.optJSONArray("data");
        // 兼容 data 为 JSON 字符串数组的返回形态
        Object dd = r.opt("data");
        if (arr == null && dd instanceof String && ((String) dd).trim().startsWith("[")) {
            try { arr = new JSONArray((String) dd); } catch (Exception ignore) { SxLog.quiet("ApiBridge", ignore); }
        }
        double km = 0; int cnt = 0;
        if (arr != null) {
            cnt = arr.length();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject t = arr.optJSONObject(i);
                if (t != null) km += t.optDouble("mileage", 0);
            }
        }
        JSONObject out = new JSONObject();
        out.put("code", r.opt("code"));
        out.put("msg", r.opt("msg"));
        out.put("count", cnt);
        out.put("km", Math.round(km * 10) / 10.0);
        out.put("trips", arr == null ? new JSONArray() : arr);
        return out;
    }

    /**
     * 车辆轨迹：行程列表 /appserver/api/cardata/historyTrack（实测可用）；
     * 传 id 时请求逐点轨迹 historyTrackDetail（部分车型返回 code 7 未开放，此时 points 为空由前端画起终点示意）。
     */
    private JSONObject trajectory(JSONObject p) throws Exception {
        if (carId().isEmpty()) throw new Exception("未获取到车辆 carId，请重新登录");
        String tok = token(), cid = carId();
        String id = p.optString("id", "");
        if (!id.isEmpty()) {
            JSONObject d = request(BASE + "/appserver/api/cardata/historyTrackDetail", "POST",
                form(new JSONObject().put("token", tok).put("carId", cid)
                    .put("isNev", 2).put("mapType", "GCJ02").put("drivingHistoryId", id)));
            JSONObject out = new JSONObject();
            out.put("code", d.opt("code"));
            out.put("msg", d.optString("msg", ""));
            out.put("points", extractTrackPoints(d.opt("data")));
            return out;
        }
        JSONObject r = request(BASE + "/appserver/api/cardata/historyTrack", "POST",
            form(new JSONObject().put("token", tok).put("carId", cid)));
        JSONArray arr = r.optJSONArray("data");
        java.util.List<JSONObject> list = new java.util.ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject x = arr.optJSONObject(i);
                if (x == null) continue;
                String tid = x.optString("drivingHistoryId", "");
                if (tid.isEmpty()) continue;
                JSONObject o = new JSONObject();
                o.put("id", tid);
                o.put("startTime", x.optString("startTime", ""));
                o.put("endTime", x.optString("endTime", ""));
                putNum(o, "spend", numOrNull(x.opt("spendTime")));
                putNum(o, "km", numOrNull(x.opt("mileage")));
                putNum(o, "avg", numOrNull(x.opt("avrgSpeed")));
                putNum(o, "oil", numOrNull(x.opt("oil")));
                putNum(o, "score", numOrNull(x.opt("score")));
                o.put("startAddr", x.optString("startAddressName", ""));
                o.put("endAddr", x.optString("endAddressName", ""));
                o.put("startPoi", x.optString("startGpsPoi", ""));
                o.put("endPoi", x.optString("endGpsPoi", ""));
                o.put("tuid", x.optString("tuid", ""));
                putNum(o, "speedUp", numOrNull(x.opt("speedUp")));
                putNum(o, "speedDown", numOrNull(x.opt("speedDown")));
                putNum(o, "sharpTurn", numOrNull(x.opt("sharpTurn")));
                putNum(o, "overSpeed", numOrNull(x.opt("overSpeed")));
                putNum(o, "privacy", numOrNull(x.opt("isPrivacyDrvingHistory")));
                list.add(o);
            }
        }
        java.util.Collections.sort(list, (a, b) ->
            b.optString("startTime", "").compareTo(a.optString("startTime", "")));
        JSONArray outList = new JSONArray();
        for (JSONObject o : list) outList.put(o);
        JSONObject out = new JSONObject();
        out.put("code", r.opt("code"));
        out.put("msg", r.optString("msg", ""));
        out.put("total", list.size());
        out.put("list", outList);
        return out;
    }

    /** 从轨迹详情响应中尽力提取 [lng,lat] 点（兼容多种字段命名） */
    private static JSONArray extractTrackPoints(Object data) throws Exception {
        final java.util.List<double[]> pts = new java.util.ArrayList<>();
        final java.util.Set<String> seen = new java.util.HashSet<>();
        extractPointsWalk(data, 0, pts, seen);
        JSONArray out = new JSONArray();
        for (double[] pt : pts) {
            JSONArray a = new JSONArray(); a.put(pt[0]); a.put(pt[1]); out.put(a);
        }
        return out;
    }
    private static void addTrackPoint(double lng, double lat, java.util.List<double[]> pts, java.util.Set<String> seen) {
        if (Double.isNaN(lng) || Double.isNaN(lat) || Double.isInfinite(lng) || Double.isInfinite(lat)) return;
        if (Math.abs(lng) <= 90 && Math.abs(lat) > 90) { double t = lng; lng = lat; lat = t; }
        if (Math.abs(lng) > 180 || Math.abs(lat) > 90) return;
        if (Math.abs(lng) < 1 && Math.abs(lat) < 1) return;
        String k = String.format(java.util.Locale.US, "%.6f,%.6f", lng, lat);
        if (!seen.add(k)) return;
        pts.add(new double[]{lng, lat});
    }
    private static Double optDbl(JSONObject o, String... ks) {
        for (String k : ks) {
            if (o.has(k) && !o.isNull(k)) { Double d = numOrNull(o.opt(k)); if (d != null) return d; }
        }
        return null;
    }
    private static void extractPointsWalk(Object o, int depth, java.util.List<double[]> pts, java.util.Set<String> seen) {
        if (o == null || o == JSONObject.NULL || depth > 6) return;
        if (o instanceof String) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(-?\\d{1,3}\\.\\d{3,})\\s*[, ]\\s*(-?\\d{1,2}\\.\\d{3,})").matcher((String) o);
            while (m.find()) addTrackPoint(Double.parseDouble(m.group(1)), Double.parseDouble(m.group(2)), pts, seen);
            return;
        }
        if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            if (a.length() >= 2 && !(a.opt(0) instanceof JSONObject) && !(a.opt(0) instanceof JSONArray)
                && !(a.opt(1) instanceof JSONObject) && !(a.opt(1) instanceof JSONArray)) {
                Double lng = numOrNull(a.opt(0)), lat = numOrNull(a.opt(1));
                if (lng != null && lat != null) { addTrackPoint(lng, lat, pts, seen); return; }
            }
            for (int i = 0; i < a.length(); i++) extractPointsWalk(a.opt(i), depth + 1, pts, seen);
            return;
        }
        if (o instanceof JSONObject) {
            JSONObject jo = (JSONObject) o;
            Double lng = optDbl(jo, "lng", "lon", "longitude", "gcjLng", "gcjLon", "bdLng", "bdLon", "wgsLng", "wgsLon", "x", "aLng");
            Double lat = optDbl(jo, "lat", "latitude", "gcjLat", "bdLat", "wgsLat", "y", "aLat");
            if (lng != null && lat != null) { addTrackPoint(lng, lat, pts, seen); return; }
            Iterator<String> it = jo.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (k.matches("(?i).*(point|track|gps|path|locat|coord|route|line|list|data|pos).*")) {
                    extractPointsWalk(jo.opt(k), depth + 1, pts, seen);
                }
            }
        }
    }

    /** 远程拍照相册（车外 360 全景 + 车内拍照） */
    private JSONObject photos(JSONObject p) throws Exception {
        if (carId().isEmpty()) throw new Exception("未获取到车辆 carId，请重新登录");
        int pi = p.optInt("pageIndex", 0), ps = p.optInt("pageSize", 40);
        String q = "/appserver/api/file/getMediaFilesByUserIdAndCarId?pageIndex=" + pi + "&pageSize=" + ps +
            "&carId=" + enc(carId()) + "&token=TOKEN";
        JSONObject r = request(withToken(BASE + q), "GET", null);
        Object data = r.opt("data");
        JSONArray list = new JSONArray();
        if (data instanceof JSONArray) list = (JSONArray) data;
        else if (data instanceof String) { try { list = new JSONArray((String) data); } catch (Exception ignore) { SxLog.quiet("ApiBridge", ignore); } }
        JSONObject out = new JSONObject();
        out.put("code", r.opt("code"));
        out.put("msg", r.opt("msg"));
        out.put("list", list);
        return out;
    }

    private static Double numOrNull(Object v) {
        if (v == null || v == JSONObject.NULL) return null;
        try { return Double.parseDouble(String.valueOf(v)); }
        catch (Exception e) { return null; }
    }

    /** 智能维保：微应用 micro.cn.com.uni.maintainNew 路由（字段见 web/API.md）
     *  GET m.iov.changan.com.cn/mt/uc/api/maintenance/next    → mileLeft/dayLeft/maintainMile/advices
     *  GET m.iov.changan.com.cn/mt/uc/api/maintenance/history → 维保记录（type=20 为下次计划，剔除）
     *  鉴权：X-VCS-User-Token + vcs-app-id=inCall + Language=zh_CN + Request-Id=UUID，GET 无 body
     */
    private JSONObject maintInfo(JSONObject p) throws Exception {
        if (token().isEmpty()) throw new Exception("请先登录");
        String cid = p.optString("carId", carId());
        if (cid.isEmpty()) throw new Exception("未获取到车辆 carId，请重新登录");
        String tok = enc(token());
        String[][] h = new String[][]{
            {"X-VCS-User-Token", token()},
            {"vcs-app-id", "inCall"},
            {"Language", "zh_CN"},
            {"Accept", "application/json, text/plain, */*"},
            {"Request-Id", java.util.UUID.randomUUID().toString()}
        };
        String qNext = IOV + "/mt/uc/api/maintenance/next?carId=" + enc(cid) +
            "&appVersion=3.2.0&token=" + tok;
        String qHist = IOV + "/mt/uc/api/maintenance/history?currentPage=1&pageSize=50&carId=" +
            enc(cid) + "&token=" + tok;
        JSONObject nxt = request(qNext, "GET", null, h);
        JSONObject hist = request(qHist, "GET", null, h);
        JSONObject d = nxt.optJSONObject("data");
        if (d == null) d = new JSONObject();
        // 零部件健康建议
        JSONArray advices = new JSONArray();
        JSONArray rawAdv = d.optJSONArray("advices");
        if (rawAdv != null) {
            for (int i = 0; i < rawAdv.length(); i++) {
                JSONObject a = rawAdv.optJSONObject(i);
                if (a == null) continue;
                JSONObject o = new JSONObject();
                o.put("code", a.optString("maintenanceCode", ""));
                o.put("name", a.optString("maintenanceName", ""));
                o.put("advise", a.optString("advise", ""));
                o.put("emergency", a.optString("emergencyLevel", ""));
                o.put("mark", a.optString("markedWords", ""));
                putNum(o, "nextMileage", numOrNull(a.opt("nextMileage")));
                putNum(o, "nextTime", numOrNull(a.opt("nextTime")));
                putNum(o, "remainPct", numOrNull(a.opt("remainPercentage")));
                advices.put(o);
            }
        }
        // 维保记录：同 historyId 多项合并；type=20 为系统预测的下次计划，不列入历史
        LinkedHashMap<String, JSONObject> map = new LinkedHashMap<>();
        JSONObject hd = hist.optJSONObject("data");
        JSONArray list = hd == null ? null : hd.optJSONArray("list");
        if (list != null) {
            for (int i = 0; i < list.length(); i++) {
                JSONObject x = list.optJSONObject(i);
                if (x == null) continue;
                int type = (int) x.optDouble("type", -1);
                if (type == 20) continue;
                String rawTime = x.optString("maintainTime", "");
                String key = x.optString("historyId", "");
                if (key.isEmpty()) key = rawTime.isEmpty() ? String.valueOf(i) : rawTime;
                JSONObject m = map.get(key);
                if (m == null) {
                    m = new JSONObject();
                    m.put("time", rawTime.length() >= 10 ? rawTime.substring(0, 10) : rawTime);
                    putNum(m, "mile", numOrNull(x.opt("maintainMile")));
                    m.put("dealer", x.optString("dealerName", ""));
                    m.put("type", type);
                    m.put("items", new JSONArray());
                    map.put(key, m);
                }
                String item = x.optString("maintainItem", "");
                JSONArray items = m.optJSONArray("items");
                if (!item.isEmpty() && items != null && items.toString().indexOf("\"" + item + "\"") < 0) {
                    items.put(item);
                }
                if (m.optString("dealer", "").isEmpty() && !x.optString("dealerName", "").isEmpty()) {
                    m.put("dealer", x.optString("dealerName", ""));
                }
            }
        }
        // 按时间倒序
        java.util.List<JSONObject> recList = new java.util.ArrayList<>(map.values());
        java.util.Collections.sort(recList, (a, b) ->
            b.optString("time", "").compareTo(a.optString("time", "")));
        JSONArray records = new JSONArray();
        Double lastMile = null;
        for (JSONObject r : recList) {
            records.put(r);
            if (lastMile == null && r.optInt("type", -1) == 0) lastMile = numOrNull(r.opt("mile"));
        }
        if (lastMile == null && recList.size() > 0) lastMile = numOrNull(recList.get(0).opt("mile"));

        JSONObject out = new JSONObject();
        out.put("code", nxt.isNull("code") ? JSONObject.NULL : nxt.opt("code"));
        out.put("msg", nxt.optString("msg", ""));
        putNum(out, "totalMile", numOrNull(d.opt("totalMile")));
        putNum(out, "mileLeft", numOrNull(d.opt("mileLeft")));
        putNum(out, "dayLeft", numOrNull(d.opt("dayLeft")));
        putNum(out, "maintainMile", numOrNull(d.opt("maintainMile")));
        out.put("maintainTime", d.optString("maintainTime", ""));
        out.put("updateTime", d.optString("updateTime", ""));
        out.put("historyId", d.optString("historyId", ""));
        putNum(out, "lastMile", lastMile);
        out.put("advices", advices);
        out.put("records", records);
        return out;
    }

    private static void putNum(JSONObject o, String k, Double v) throws Exception {
        if (v == null) o.put(k, JSONObject.NULL); else o.put(k, v);
    }

    /** 官方车辆体检：仅取页面使用的 getCheckResult + getCheckList（2 个并发请求，替代原先 4 个） */
    private JSONObject carcheck(JSONObject p) throws Exception {
        if (token().isEmpty() || carId().isEmpty()) throw new Exception("请先登录并选择车辆");
        final String f = form(new JSONObject()
            .put("carId", p.optString("carId", carId()))
            .put("token", token()));
        final JSONObject[] holder = new JSONObject[2];
        java.util.concurrent.Future<?> t = SxTask.run("ApiBridge", new Runnable() {
            @Override public void run() {
                try { holder[1] = request(BASE + "/appserver/api/carcheck/getCheckList", "POST", f); }
                catch (Exception ignore) { SxLog.quiet("ApiBridge", ignore); }
            }
        });
        JSONObject result = request(BASE + "/appserver/api/carcheck/getCheckResult", "POST", f);
        try { t.get(26, java.util.concurrent.TimeUnit.SECONDS); } catch (Exception ignore) { SxLog.quiet("ApiBridge", ignore); }
        JSONObject list = holder[1] == null ? new JSONObject() : holder[1];
        JSONObject out = new JSONObject();
        out.put("code", result.opt("code"));
        out.put("msg", result.opt("msg"));
        Object rd = result.opt("data");
        out.put("result", rd == null ? JSONObject.NULL : rd);
        JSONArray la = new JSONArray();
        Object ld = list.opt("data");
        if (ld instanceof JSONArray) la = (JSONArray) ld;
        out.put("list", la);
        return out;
    }

    /** 蓝牙钥匙：ostsp 车主云网关的授权项 / 车主钥匙 / 分享钥匙 */
    private JSONObject setCar(JSONObject p) throws Exception {
        String cid = p.optString("carId", carId());
        String targetVin = p.optString("vin", "").trim();
        if (targetVin.isEmpty()) targetVin = sp.getString("vin", "");
        String targetFc = "";
        SharedPreferences.Editor ed = sp.edit().putString("carId", cid);
        // 切车后按 carId 从云端车辆列表缓存同步对应昵称 / VIN / funCode（每位用户不同）
        try {
            String cars = sp.getString("cars", "");
            if (!cars.isEmpty() && !cid.isEmpty()) {
                JSONArray arr = new JSONObject(cars).optJSONArray("data");
                if (arr != null) for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String id = o.optString("carId", o.optString("id", ""));
                    if (cid.equals(id)) {
                        String nick = firstNonEmpty(o, "carName", "nickName", "nickname", "vehicleName");
                        if (!nick.isEmpty()) ed.putString("carName", nick);
                        // 切车同步该车 VIN / funCode（服务端按 VIN/配置码下发）
                        String v = o.optString("vin", "");
                        if (!v.isEmpty()) targetVin = v;
                        String f = funCodeOf(o);
                        if (!f.isEmpty()) targetFc = f;
                        break;
                    }
                }
            }
        } catch (Exception ignore) { SxLog.quiet("ApiBridge", ignore); }
        // 列表里没带 funCode 时，按“切换后的目标 VIN”取专属缓存（不能用旧车 VIN，否则会串配置）
        if (targetFc.isEmpty() && !targetVin.isEmpty()) {
            targetFc = sp.getString("funCode_" + targetVin, "");
        }
        if (!targetVin.isEmpty()) ed.putString("vin", targetVin);
        if (!targetFc.isEmpty()) ed.putString("funCode", targetFc);
        ed.apply();
        return new JSONObject().put("ok", true);
    }

    private JSONObject setPin(JSONObject p) throws Exception {
        sp.edit().putString("pinCode", p.optString("pin", "")).apply();
        return new JSONObject().put("ok", true);
    }

    /**
     * 云端车机蓝牙地址探测（换手机 / 地址池为空时的自动定点连接来源）：
     * 遍历本账号可用的云端车辆、车辆数据与数字钥匙接口，
     * 采集字段名或值中含 MAC 地址的条目。只输出路径与 MAC，绝不输出 token/手机号/钥匙材料。
     * 探测到的 MAC 仅作为候选，必须经 BleEngine SELECT AID + 0x9000 双向认证才能进入地址池。
     */
    public JSONObject cloudBleProbe() throws Exception {
        JSONObject out = new JSONObject();
        JSONArray hits = new JSONArray();
        JSONArray errors = new JSONArray();
        String tk = token(), cid = carId();
        java.util.List<String[]> endpoints = new java.util.ArrayList<>();
        endpoints.add(new String[]{"cars",
                withToken(BASE + "/app2/api/user/cars?type=0&token=TOKEN"), "GET", null});
        if (!cid.isEmpty()) {
            endpoints.add(new String[]{"getCarData",
                    withToken(BASE + "/appserver/api/index/getCarData?carId=" + enc(cid) +
                            "&loading=false&ErrorAutoProjectile=false&token=TOKEN"), "POST", ""});
            endpoints.add(new String[]{"securityKey",
                    withToken(BASE + "/app2/api/v2/security/key?carId=" + enc(cid) +
                            "&moblie=&token=TOKEN"), "GET", null});
            endpoints.add(new String[]{"getControlInfo", BASE + "/api/car/getControlInfo",
                    "POST", form(new JSONObject().put("token", tk).put("carId", cid).put("isNev", "0"))});
        }
        java.util.regex.Pattern macPat = java.util.regex.Pattern.compile(
                "(?:[0-9A-Fa-f]{2}[:\\-]){5}[0-9A-Fa-f]{2}");
        java.util.regex.Pattern keyPat = java.util.regex.Pattern.compile(
                "mac|ble|bluetooth|btaddr|rfaddr|btmac|addr", java.util.regex.Pattern.CASE_INSENSITIVE);
        java.util.Set<String> macs = new java.util.LinkedHashSet<>();
        for (String[] ep : endpoints) {
            try {
                JSONObject r = request(ep[1], ep[2], ep[3]);
                collectBleHits(r, ep[0], "", keyPat, macPat, hits, macs, 0);
                java.util.List<String> topKeys = new java.util.ArrayList<>();
                Iterator<String> kit = r.keys();
                while (kit.hasNext()) topKeys.add(kit.next());
                Log.i(TAG, "cloudBleProbe " + ep[0] + " code=" + r.opt("code") +
                        " status=" + r.opt("status_code") + " topKeys=" + topKeys);
            } catch (Throwable t) {
                errors.put(ep[0] + ": " + t.getClass().getSimpleName());
                Log.i(TAG, "cloudBleProbe " + ep[0] + " failed " + t.getClass().getSimpleName());
            }
        }
        try {
            JSONArray ma = new JSONArray();
            for (String m : macs) ma.put(m);
            out.put("ok", true).put("macs", ma).put("hits", hits).put("errors", errors);
            Log.i(TAG, "云端 MAC 探测结束：命中 " + hits.length() + " 项，候选 MAC " + ma);
        } catch (Throwable t) {
            Log.e(TAG, "cloudBleProbe result", t);
        }
        return out;
    }

    private static void collectBleHits(Object node, String ep, String path,
                                       java.util.regex.Pattern keyPat,
                                       java.util.regex.Pattern macPat,
                                       JSONArray hits, java.util.Set<String> macs, int depth) {
        if (node == null || depth > 12) return;
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (k == null || k.toLowerCase(java.util.Locale.ROOT).contains("token")
                        || k.toLowerCase(java.util.Locale.ROOT).contains("secret")) continue;
                String p = path.isEmpty() ? k : path + "." + k;
                Object v = o.opt(k);
                if (v instanceof String && ((String) v).trim().startsWith("{")) {
                    try { v = new JSONObject((String) v); } catch (Throwable ignore) { SxLog.quiet("ApiBridge", ignore); }
                } else if (v instanceof String && ((String) v).trim().startsWith("[")) {
                    try { v = new JSONArray((String) v); } catch (Throwable ignore) { SxLog.quiet("ApiBridge", ignore); }
                }
                recordBleHit(ep, p, v, keyPat, macPat, hits, macs);
                collectBleHits(v, ep, p, keyPat, macPat, hits, macs, depth + 1);
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length() && i < 40; i++) {
                collectBleHits(a.opt(i), ep, path + "[" + i + "]", keyPat, macPat, hits, macs, depth + 1);
            }
        }
    }

    private static void recordBleHit(String ep, String path, Object v,
                                     java.util.regex.Pattern keyPat,
                                     java.util.regex.Pattern macPat,
                                     JSONArray hits, java.util.Set<String> macs) {
        if (v == null || v instanceof JSONObject || v instanceof JSONArray) return;
        String s = String.valueOf(v);
        String key = path.substring(path.lastIndexOf('.') + 1);
        java.util.regex.Matcher mm = macPat.matcher(s);
        boolean hasMac = mm.find();
        if (hasMac) {
            do {
                String mac = mm.group().replace('-', ':').toUpperCase(java.util.Locale.ROOT);
                macs.add(mac);
            } while (mm.find());
        }
        boolean keyHit = keyPat.matcher(key).find();
        if (!hasMac && !keyHit) return;
        String safe = s.length() > 160 ? s.substring(0, 160) + "..." : s;
        if (s.length() > 80 && !hasMac) safe = "<len=" + s.length() + ">";
        try {
            hits.put(new JSONObject().put("api", ep).put("path", path).put("value", safe));
        } catch (Throwable ignore) { SxLog.quiet("ApiBridge", ignore); }
    }
}




