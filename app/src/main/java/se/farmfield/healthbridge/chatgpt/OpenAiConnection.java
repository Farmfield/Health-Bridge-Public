package se.farmfield.healthbridge.chatgpt;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Shared HTTP helpers for the ChatGPT connection. */
public final class OpenAiConnection {
    private OpenAiConnection() { }

    static String read(InputStream input, int limit) throws Exception {
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) {
                if (out.size() + count > limit) throw new Exception("Response too large");
                out.write(buffer, 0, count);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    static HttpURLConnection connect(String url, String method, String token) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(60000);
        connection.setInstanceFollowRedirects(false);
        if (token != null) connection.setRequestProperty("Authorization", "Bearer " + token);
        connection.setRequestProperty("Accept", "application/json");
        return connection;
    }

    static void send(HttpURLConnection connection, String contentType, String data) throws Exception {
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", contentType);
        try (OutputStream out = connection.getOutputStream()) {
            out.write(data.getBytes(StandardCharsets.UTF_8));
        }
    }

    static String failure(int status) {
        if (status == 401) return "The ChatGPT session is no longer accepted (401). Reconnect ChatGPT.";
        if (status == 403) return "ChatGPT denied access (403). Check the account and ChatGPT plan.";
        if (status == 429) return "ChatGPT usage limit reached (429). Try again later or check the plan.";
        if (status >= 500) return "ChatGPT had a server error (HTTP " + status + "). Try again.";
        return "ChatGPT request failed (HTTP " + status + ").";
    }
}
