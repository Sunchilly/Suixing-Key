package com.changan.carctrl;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 极简 HTTP 出口。工程不引第三方网络库，所有请求都从这里走：
 * 统一超时、统一公共请求头、统一读响应与关连接，避免每个调用点各写一遍连接代码。
 */
public final class Http {

    private Http() {}

    /** 状态码 + 响应正文。非 2xx/3xx 也照常返回正文，由调用方判 code。 */
    public static final class Res {
        public final int code;
        public final String body;

        Res(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    /**
     * 发一个请求。
     *
     * @param contentType 有请求体时生效，写进 Content-Type；无请求体传 null
     * @param body        请求体字节，GET 传 null
     * @param headers     附加请求头，元素为 {key, value}，可为 null
     * @param timeoutMs   连接与读取超时，两者取同一值
     */
    public static Res send(String url, String method, String contentType, byte[] body,
                           String[][] headers, int timeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setRequestMethod(method);
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            if (headers != null) {
                for (String[] kv : headers) {
                    if (kv != null && kv.length == 2) conn.setRequestProperty(kv[0], kv[1]);
                }
            }
            if (body != null) {
                conn.setDoOutput(true);
                if (contentType != null) conn.setRequestProperty("Content-Type", contentType);
                conn.setRequestProperty("Content-Length", String.valueOf(body.length));
                OutputStream os = conn.getOutputStream();
                try {
                    os.write(body);
                    os.flush();
                } finally {
                    os.close();
                }
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream();
            String data = "";
            if (in != null) {
                BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                try {
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    data = sb.toString();
                } finally {
                    br.close();
                }
            }
            return new Res(code, data);
        } finally {
            conn.disconnect();
        }
    }
}
