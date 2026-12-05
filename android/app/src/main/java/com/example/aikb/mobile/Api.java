package com.example.aikb.mobile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;

/**
 * 极简 HTTP 客户端：只依赖 Android 内置的 org.json 与 HttpURLConnection，
 * 不引入 OkHttp/Retrofit，保证 APK 体积与构建链路（javac + d8）简单可控。
 */
final class Api {

    /** 默认指向运行中的服务（与本机控制台同一个后端） */
    static String baseUrl = "http://192.168.0.103:8080";
    static String token;

    static class ApiError extends Exception {
        ApiError(String message) {
            super(message);
        }
    }

    static JSONObject login(String base, String username, String password) throws Exception {
        JSONObject body = new JSONObject();
        body.put("username", username);
        body.put("password", password);
        return data(request("POST", base, "/api/auth/login", body));
    }

    static JSONObject me() throws Exception {
        return data(request("GET", baseUrl, "/api/auth/me", null));
    }

    static JSONObject ask(String question, String sessionId, int topK) throws Exception {
        JSONObject body = new JSONObject();
        body.put("question", question);
        body.put("sessionId", sessionId);
        body.put("topK", topK);
        return data(request("POST", baseUrl, "/api/chat/ask", body));
    }

    static JSONObject agent(String message, String sessionId) throws Exception {
        JSONObject body = new JSONObject();
        body.put("message", message);
        body.put("sessionId", sessionId);
        return data(request("POST", baseUrl, "/api/agent/chat", body));
    }

    static JSONArray docs() throws Exception {
        JSONObject json = request("GET", baseUrl, "/api/doc/list", null);
        JSONArray array = json.optJSONArray("data");
        return array == null ? new JSONArray() : array;
    }

    static JSONArray hitTest(String question, long kbId, int topK) throws Exception {
        JSONObject body = new JSONObject();
        body.put("question", question);
        body.put("kbId", kbId);
        body.put("topK", topK);
        JSONObject json = request("POST", baseUrl, "/api/hit-test", body);
        JSONArray array = json.optJSONArray("data");
        return array == null ? new JSONArray() : array;
    }

    private static JSONObject data(JSONObject envelope) throws ApiError {
        JSONObject data = envelope.optJSONObject("data");
        if (data == null) {
            throw new ApiError(envelope.optString("message", "服务未返回数据"));
        }
        return data;
    }

    private static JSONObject request(String method, String base, String path, JSONObject body)
            throws Exception {
        if (base == null || base.trim().isEmpty()) {
            throw new ApiError("请先填写服务地址");
        }
        String url = base.trim().replaceAll("/+$", "") + path;
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(90000);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("Accept-Encoding", "gzip");
        if (token != null && !token.isEmpty()) {
            connection.setRequestProperty("Authorization", "Bearer " + token);
        }
        if (body != null) {
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
        }

        int status = connection.getResponseCode();
        InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        String text = read(stream, connection.getContentEncoding());

        JSONObject json;
        try {
            json = new JSONObject(text == null || text.isEmpty() ? "{}" : text);
        } catch (Exception e) {
            throw new ApiError(status == 401 ? "登录已过期，请重新登录"
                    : "服务返回无法解析（HTTP " + status + "），请确认地址指向 ai-kb-agent 服务");
        }
        int bizCode = json.optInt("code", status);
        if (status >= 400 || bizCode != 200) {
            String message = json.optString("message", "");
            if (message.isEmpty()) {
                message = status == 401 ? "登录已过期，请重新登录" : "请求失败（HTTP " + status + "）";
            }
            throw new ApiError(message);
        }
        return json;
    }

    private static String read(InputStream stream, String encoding) throws Exception {
        if (stream == null) {
            return "";
        }
        InputStream in = "gzip".equalsIgnoreCase(encoding) ? new GZIPInputStream(stream) : stream;
        StringBuilder builder = new StringBuilder();
        byte[] buffer = new byte[4096];
        int length;
        while ((length = in.read(buffer)) > 0) {
            builder.append(new String(buffer, 0, length, StandardCharsets.UTF_8));
        }
        in.close();
        return builder.toString();
    }
}
