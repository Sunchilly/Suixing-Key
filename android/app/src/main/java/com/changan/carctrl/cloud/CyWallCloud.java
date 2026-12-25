package com.changan.carctrl.cloud;

import com.changan.carctrl.SxLog;

import android.content.Context;
import android.content.ContextWrapper;
import android.util.Log;

import com.changan.carctrl.key.DigitalKeyRepository;
import com.com.forpro.guard.handlers.CYWALLController;
import com.gieseckedeverient.vkeyapp.vkeytools.cywalltls.CyWallWrapper;
import com.gieseckedeverient.vkeyapp.vkeytools.cywalltls.tls.ConnectionInfoObject;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import io.github.aw1y2z.changan.data.DkCore;

/**
 * CyWall 云端钥匙编排：
 *   init(license) → setup → getCYWALLId
 *   registerSdk{token,cywallid,pubkey,appId} → wrapkey/privkey/cert/jwt
 *   reqVkUpdate{cywallid} → downloadIds
 *   getNotDownloadVkeyInfo{cywallid,downloadIds} → certId 列表
 *   reqVkDownload{cywallid,reqid} → kcom/krindex/discval/cert
 *   九段材料 → DigitalKeyRepository.importKey
 *
 * 传输：走 CyWall 自带 mTLS（tlsConnect/tlsWrite/tlsRead），不是普通 HTTPS，
 * 请求头 signature = SHA-256(body) 小写十六进制，token 头带开放平台授权票。
 */
public final class CyWallCloud {
    private static final String TAG = "CyWallCloud";

    private final Context ctx;
    private final CYWALLController engine = new CYWALLController();
    private final CyWallWrapper tls = CyWallWrapper.getInstance();

    private String host;
    private String path;
    private String license;

    public CyWallCloud(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    private static String str(int i) {
        try {
            String s = DkCore.INSTANCE.str(i);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    /* ---------------- 设备身份 ---------------- */

    /** 初始化 CyWall 安全引擎与 TLS 设备身份，返回 cywallid。 */
    public String ensureIdentity(JSONObject log) {
        host = str(47);
        path = str(48);
        license = str(13);
        if (host.isEmpty()) host = "dck3.iov.changan.com.cn";
        if (path.isEmpty()) path = "/vkey/appsvr/appsvr/v2/";
        if (license.isEmpty()) license = "license-prod.cywall";
        try {
            File f = new File(ctx.getFilesDir(), license);
            if (!f.exists()) {
                try (java.io.InputStream in = ctx.getAssets().open(license);
                     java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
                    byte[] b = new byte[8192];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                }
            }
        } catch (Throwable t) {
            log("license 复制失败：" + t);
        }
        String dir = ctx.getFilesDir().getAbsolutePath();
        int rc = engine.CYWALLWrapperInit(dir, new ContextWrapper(ctx), license);
        log("CYWALLWrapperInit rc=" + rc);
        try {
            int irc = tls.initCyWall(ctx, license);
            log("tls.initialize rc=" + irc);
        } catch (Throwable t) {
            log("tls.initialize 异常：" + t);
        }
        try {
            Object setup = tls.setup();
            log("setup=" + setup);
        } catch (Throwable t) {
            log("setup 异常：" + t);
        }
        String id = "";
        for (int i = 0; i < 3 && id.isEmpty(); i++) {
            try {
                String v = engine.CYWALLWrapperGetCYWALLId();
                if (v != null) id = v;
            } catch (Throwable t) {
                log("getCYWALLId 异常：" + t);
            }
            if (id.isEmpty()) sleep(400);
        }
        log("cywallid=" + id);
        return id;
    }

    /* ---------------- mTLS 请求 ---------------- */

    private JSONObject post(String method, String body, String token) {
        int fd = -1;
        try {
            ConnectionInfoObject conn = tls.tlsConnect(host, 443, 15000);
            fd = conn == null ? -1 : conn.getSocketDescriptor();
            if (fd < 0) {
                Log.w(TAG, "tlsConnect 失败 " + host);
                return null;
            }
            byte[] data = body.getBytes(StandardCharsets.UTF_8);
            StringBuilder sb = new StringBuilder();
            sb.append("POST ").append(path).append(method).append(" HTTP/1.1\r\n")
              .append("Host: ").append(host).append("\r\n")
              .append("Cache-Control: no-cache\r\n")
              .append("signature: ").append(sha256(body)).append("\r\n");
            if (token != null && !token.isEmpty()) sb.append("token: ").append(token).append("\r\n");
            sb.append("Content-Type: application/json; charset=utf-8\r\n")
              .append("Content-Length: ").append(data.length).append("\r\n")
              .append("Connection: close\r\n")
              .append("User-Agent: okhttp/3.10.0\r\n\r\n")
              .append(body);
            tls.tlsWrite(fd, sb.toString().getBytes(StandardCharsets.UTF_8));

            StringBuilder resp = new StringBuilder();
            int idle = 0;
            for (int i = 0; i < 80; i++) {
                byte[] chunk = tls.tlsRead(fd, 4096);
                if (chunk != null && chunk.length > 0) {
                    resp.append(new String(chunk, StandardCharsets.UTF_8));
                    // 不能“见到第一个 }”就停：reqVkUpdate 这类响应里 restoreVkey 是嵌套对象，
                    // 早停会把外层对象截断，解析直接变 null，误判成“下发失败”。
                    String cur = resp.toString();
                    if (cur.contains("\r\n0\r\n\r\n") || cur.endsWith("\n0\n\n")) break;
                    if (extractJson(cur) != null && !cur.contains("chunked")) break;
                } else if (++idle > 3 && resp.length() > 0) {
                    break;
                }
                sleep(120);
            }
            JSONObject json = extractJson(resp.toString());
            Log.i(TAG, method + " => " + (json == null ? resp.toString() : json.toString()));
            return json;
        } catch (Throwable t) {
            Log.w(TAG, method + " 失败", t);
            return null;
        } finally {
            if (fd >= 0) {
                try { tls.tlsClose(fd); } catch (Throwable ignore) { SxLog.quiet("CyWallCloud", ignore); }
            }
        }
    }

    /** 从 HTTP 响应文本里抠出第一个完整 JSON 对象（去 chunked 长度行，按括号配对截取）。 */
    private static JSONObject extractJson(String raw) {
        int i = raw.indexOf('{');
        if (i < 0) return null;
        String s = raw.substring(i)
                .replaceAll("\r\n[0-9a-fA-F]{1,6}\r\n", "")
                .replaceAll("\n[0-9a-fA-F]{1,6}\n", "");
        // 按括号配对找最外层对象结尾；用第一个 } 会把嵌套对象截断成非法 JSON
        int depth = 0, end = -1;
        boolean inStr = false, esc = false;
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            if (inStr) {
                if (esc) esc = false;
                else if (c == '\\') esc = true;
                else if (c == '"') inStr = false;
                continue;
            }
            if (c == '"') inStr = true;
            else if (c == '{') depth++;
            else if (c == '}') {
                if (--depth == 0) { end = k; break; }
            }
        }
        if (end < 0) return null;
        try {
            return new JSONObject(s.substring(0, end + 1));
        } catch (Throwable t) {
            return null;
        }
    }

    /* ---------------- 全流程 ---------------- */

    /** 用开放平台 token 走完整签发/认领流程；返回结果 JSON。 */
    public JSONObject provision(String openToken, JSONObject log) {
        JSONObject out = new JSONObject();
        try {
            if (openToken == null || openToken.isEmpty()) {
                return out.put("ok", false).put("error", "缺少开放平台 token，请先扫码登录");
            }
            String cywallid = ensureIdentity(log);
            if (cywallid.isEmpty()) return out.put("ok", false).put("error", "设备身份未就绪（cywallid 为空）");
            out.put("cywallid", cywallid);

            // ① registerSdk
            JSONObject reg = new JSONObject()
                    .put("token", openToken)
                    .put("cywallid", cywallid)
                    .put("pubkey", "111")
                    .put("appId", str(44).isEmpty() ? "com.changan." + "uni" : str(44));
            JSONObject r1 = post("registerSdk", reg.toString(), null);
            log("registerSdk => " + (r1 == null ? "null" : r1.toString()));
            if (r1 == null || r1.optInt("code", -1) != 0) {
                return out.put("ok", false).put("stage", "registerSdk").put("resp", r1 == null ? JSONObject.NULL : r1);
            }
            String wrapkey = r1.optString("wrapkey");
            String privkey = r1.optString("privkey");
            String cert = r1.optString("cert");
            String jwt = r1.optString("token");
            String userHash = r1.optString("userHash");
            out.put("jwtLen", jwt.length()).put("userHash", userHash);

            byte[] wk = hex(wrapkey);
            byte[] pk = hex(privkey);
            if (wk != null) log("saveWrappedKey=" + engine.saveWrappedKey(wk, wk.length));
            if (pk != null) log("savePrivateKey=" + engine.savePrivateKey(pk, pk.length));

            // ② 对账
            JSONObject r2 = post("reqVkUpdate", new JSONObject().put("cywallid", cywallid).toString(), jwt);
            log("reqVkUpdate => " + (r2 == null ? "null" : r2.toString()));
            if (r2 == null || r2.optInt("code", -1) != 0) {
                return out.put("ok", false).put("stage", "reqVkUpdate").put("resp", r2 == null ? JSONObject.NULL : r2);
            }
            List<String> downloadIds = strList(r2.optJSONArray("downloadIds"));
            out.put("downloadIds", downloadIds.size());
            if (downloadIds.isEmpty()) {
                return out.put("ok", false).put("stage", "reqVkUpdate")
                        .put("error", "云端没有可下载的钥匙条目（downloadIds=0）").put("resp", r2);
            }

            // ③ 查可认领条目
            JSONArray ids = new JSONArray();
            for (String s : downloadIds) ids.put(s);
            JSONObject r3 = post("getNotDownloadVkeyInfo",
                    new JSONObject().put("cywallid", cywallid).put("downloadIds", ids).toString(), jwt);
            log("getNotDownloadVkeyInfo => " + (r3 == null ? "null" : r3.toString()));
            JSONArray infos = r3 == null ? null : r3.optJSONArray("vkeyInfos");
            if (infos == null && r3 != null) infos = r3.optJSONArray("vKeyInfos");
            if (infos == null || infos.length() == 0) {
                return out.put("ok", false).put("stage", "getNotDownloadVkeyInfo")
                        .put("resp", r3 == null ? JSONObject.NULL : r3);
            }
            List<String> reqIds = new ArrayList<>();
            for (int i = 0; i < infos.length(); i++) {
                JSONObject o = infos.optJSONObject(i);
                if (o == null) continue;
                String id = firstNonEmpty(o, "certId", "certid", "reqId", "downloadId");
                if (!id.isEmpty()) reqIds.add(id);
            }
            out.put("reqIds", reqIds.size());

            // ④ 逐个下载
            DigitalKeyRepository repo = new DigitalKeyRepository(ctx);
            JSONArray done = new JSONArray();
            for (String reqid : reqIds) {
                JSONObject r4 = post("reqVkDownload",
                        new JSONObject().put("cywallid", cywallid).put("reqid", reqid).toString(), jwt);
                if (r4 == null || r4.optInt("code", -1) != 0) {
                    log("reqVkDownload(" + reqid + ") 失败：" + r4);
                    continue;
                }
                String kcom = r4.optString("kcom");
                int krindex = r4.optInt("krindex", -1);
                String discval = r4.optString("discval");
                String cert2 = r4.optString("cert");
                String sn = sni(cert2);
                if (kcom.isEmpty() || krindex < 0 || sn.length() != 32) {
                    log("材料不完整 krindex=" + krindex + " sn=" + sn);
                    continue;
                }
                repo.importKey(chanyk1(wrapkey, privkey, kcom, krindex, discval, sn, userHash, cywallid, cert2), "cywall:" + cywallid);
                done.put(new JSONObject().put("krIndex", krindex).put("sn", sn));
                log("认领成功 krIndex=" + krindex + " sn=" + sn);
            }
            out.put("ok", done.length() > 0).put("keys", done);
            if (done.length() == 0) out.put("error", "下载到条目但材料不完整");
            return out;
        } catch (Throwable t) {
            Log.w(TAG, "provision 异常", t);
            try { return out.put("ok", false).put("error", String.valueOf(t)); } catch (Exception ignore) { return out; }
        }
    }

    /* ---------------- 工具 ---------------- */

        private static String chanyk1(String wrapkey, String privkey, String kcom, int krIndex, String discval,
                                 String sn, String personId, String cywallid, String cert) {
        String plain = wrapkey + "|" + privkey + "|" + kcom + "|" + krIndex + "|" + discval + "|"
                + sn + "|" + personId + "|" + cywallid + "|" + cert;
        return "CHANVK1:" + android.util.Base64.encodeToString(
                plain.getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
    }

    private static void log(String s) { Log.i(TAG, s); }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static String sha256(String s) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static byte[] hex(String s) {
        if (s == null || s.isEmpty() || s.length() % 2 != 0) return null;
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(s.charAt(i * 2), 16);
            int lo = Character.digit(s.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) return null;
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static List<String> strList(JSONArray a) {
        List<String> out = new ArrayList<>();
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i);
            if (s != null && !s.isEmpty()) out.add(s);
        }
        return out;
    }

    private static String firstNonEmpty(JSONObject o, String... keys) {
        for (String k : keys) {
            String v = o.optString(k);
            if (v != null && !v.isEmpty()) return v;
        }
        return "";
    }

    /** 证书里 9310 后的 32 位就是钥匙序号 sn。 */
    private static String sni(String cert) {
        if (cert == null) return "";
        int i = cert.indexOf("9310");
        if (i < 0 || cert.length() < i + 36) return "";
        return cert.substring(i + 4, i + 36);
    }
}
