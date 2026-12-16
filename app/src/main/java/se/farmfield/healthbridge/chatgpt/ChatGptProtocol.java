package se.farmfield.healthbridge.chatgpt;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;
import org.json.JSONArray;

final class ChatGptProtocol {
    private ChatGptProtocol() { }
    static String oauthErrorCode(String body) {
        try {
            JSONObject json = new JSONObject(body);
            String code = json.optString("error", "");
            if (json.optJSONObject("error") != null) code = json.getJSONObject("error").optString("code", "");
            return java.util.Arrays.asList("invalid_grant", "invalid_client", "invalid_scope", "invalid_request", "unauthorized_client", "access_denied", "server_error", "temporarily_unavailable").contains(code) ? code : "";
        } catch (Exception ignored) { return ""; }
    }
    /** Never show exception messages: they may contain tokens or callback URLs. */
    static String operationFailure(String stage, Exception failure) {
        String detail;
        if (failure instanceof java.net.SocketTimeoutException) detail = "The request timed out.";
        else if (failure instanceof java.net.UnknownHostException) detail = "The server name could not be resolved.";
        else if (failure instanceof javax.net.ssl.SSLException) detail = "The secure connection could not be established.";
        else if (failure instanceof java.security.GeneralSecurityException) detail = "The device could not read or protect the saved credential.";
        else if (failure instanceof java.io.IOException) detail = "A network or connection error occurred.";
        else detail = "An unexpected response or device error occurred.";
        return "ChatGPT failed while " + stage + ": " + detail + " [" + failure.getClass().getSimpleName() + "]";
    }
    static void writeCallbackResponse(java.io.OutputStream out, boolean accepted) {
        String body = accepted ? "Authorization response received. Return to Health Bridge to finish sign-in. This page does not confirm that app sign-in succeeded." : "Invalid request.";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 " + (accepted ? "200 OK" : "400 Bad Request") + "\r\nContent-Type: text/plain; charset=utf-8\r\nCache-Control: no-store\r\nContent-Security-Policy: default-src 'none'\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\nContent-Length: " + bytes.length + "\r\n\r\n";
        try { out.write(headers.getBytes(StandardCharsets.US_ASCII)); out.write(bytes); out.flush(); }
        catch (java.io.IOException browserClosed) { /* Browser acknowledgement must not abort the OAuth code exchange. */ }
    }
    static final class UsageLimitException extends Exception {
        UsageLimitException(String message) { super(message); }
    }

    static String usageLimitMessage() {
        return "ChatGPT rejected this request under a sharing usage limit. " +
            "This does not prove that the whole plan is exhausted; an app-specific allowance or " +
            "the requested generation budget can also be involved. Check ChatGPT Settings → Usage " +
            "and the Health Bridge app limit. [subscription_sharing_usage_limit_exceeded]";
    }

    static boolean isUsageLimit(String code, String message) {
        String lowerCode = code == null ? "" : code.toLowerCase(Locale.ROOT);
        String lowerMessage = message == null ? "" : message.toLowerCase(Locale.ROOT);
        return lowerCode.contains("subscription_sharing_usage_limit") ||
            lowerMessage.contains("subscription sharing usage limit");
    }

    static void checkUsageLimit(String body) throws UsageLimitException {
        try {
            JSONObject json = new JSONObject(body);
            JSONObject error = json.optJSONObject("error");
            String code = error == null ? json.optString("code", "") : error.optString("code", "");
            String message = error == null ? json.optString("message", "") : error.optString("message", "");
            if (isUsageLimit(code, message)) throw new UsageLimitException(usageLimitMessage());
        } catch (org.json.JSONException ignored) {
            // HTTP status handling still reports malformed or non-JSON errors.
        }
    }

    static String httpFailure(int status, String body) {
        String message = errorMessage(body);
        try { checkUsageLimit(body); }
        catch (UsageLimitException limit) { return limit.getMessage() + " (HTTP " + status + ")"; }
        if (status == 400) {
            if (message.toLowerCase(Locale.ROOT).contains("reasoning")) {
                return "The selected thinking level is not supported by this model. " +
                    "Choose Model default or another model. (HTTP 400)";
            }
            if (message.toLowerCase(Locale.ROOT).contains("web_search") ||
                message.toLowerCase(Locale.ROOT).contains("tool_choice") ||
                message.toLowerCase(Locale.ROOT).contains("\"tools\"")) {
                return "ChatGPT rejected the required live web-search request. (HTTP 400" +
                    (message.isEmpty() ? ")" : ": " + message + ")");
            }
            return "ChatGPT rejected the request (HTTP 400" +
                (message.isEmpty() ? ")." : ": " + message + ")");
        }
        if (status == 401) return "The ChatGPT session is no longer accepted (401). Reconnect ChatGPT.";
        if (status == 403) return "ChatGPT denied access (403). Check the account and ChatGPT plan.";
        if (status == 429) return "ChatGPT rate-limited this request (HTTP 429). Try again later." + (message.isEmpty() ? "" : " " + message);
        if (status >= 500) return "ChatGPT had a server error (HTTP " + status + "). Try again.";
        return "ChatGPT request failed (HTTP " + status + ")" +
            (message.isEmpty() ? "." : ": " + message);
    }

    static String errorMessage(String body) {
        if (body == null || body.isEmpty()) return "";
        try {
            JSONObject json = new JSONObject(body);
            Object error = json.opt("error");
            String message;
            if (error instanceof JSONObject) {
                JSONObject object = (JSONObject) error;
                message = object.optString("message", "");
                if (message.isEmpty()) message = object.optString("code", "");
            } else if (error != null) {
                message = String.valueOf(error);
            } else {
                message = json.optString("message", json.optString("detail", ""));
            }
            return sanitizeMessage(message);
        } catch (Exception ignored) {
            return "";
        }
    }

    static String sanitizeMessage(String message) {
        if (message == null) return "";
        String clean = message
            .replaceAll("[\\r\\n\\t]+", " ")
            .replaceAll("[\\u0000-\\u001F]", "")
            .replaceAll("\\s+", " ")
            .trim();
        if (clean.length() > 280) clean = clean.substring(0, 277) + "...";
        return clean;
    }

    static JSONArray modelArray(JSONObject response) {
        JSONArray models = response.optJSONArray("models");
        if (models == null) models = response.optJSONArray("data");
        return models == null ? new JSONArray() : models;
    }

    static List<String> modelSlugs(JSONArray models) {
        java.util.Set<String> slugs = new java.util.LinkedHashSet<>();
        if (models != null) for (int i = 0; i < models.length(); i++) {
            JSONObject item = models.optJSONObject(i);
            if (item == null) continue;
            String visibility = item.optString("visibility", "");
            if (!visibility.isEmpty() && !"list".equals(visibility) && !"default".equals(visibility)) continue;
            String slug = item.optString("slug", "").trim();
            if (slug.isEmpty()) slug = item.optString("id", "").trim();
            if (!slug.isEmpty()) slugs.add(slug);
        }
        return new ArrayList<>(slugs);
    }
    static String selectModel(JSONArray models, String preferred) throws Exception {
        String selected = null; int best = Integer.MAX_VALUE;
        for (String slug : modelSlugs(models)) {
            if (!preferred.isEmpty() && preferred.equals(slug)) return slug;
            String lower = slug.toLowerCase(java.util.Locale.ROOT);
            int rank = lower.equals("gpt-6-luna") ? 0 : lower.contains("luna") ? 1 : lower.contains("mini") ? 2 : lower.contains("sol") ? 4 : lower.contains("terra") ? 5 : lower.contains("astra") ? 8 : 6;
            if (rank < best) { selected = slug; best = rank; }
        }
        if (!preferred.isEmpty()) throw new Exception("The selected ChatGPT model is unavailable. Choose another model or Automatic in Settings.");
        return selected;
    }
    static String reportReasoning(String model) {
        String lower = model.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("gpt-6") && lower.contains("terra")) return "high";
        if (lower.startsWith("gpt-6") || lower.startsWith("gpt-5") || lower.startsWith("o3") || lower.startsWith("o4")) return "medium";
        return "model default";
    }
    static String reasoningFor(String model, String requested) {
        if (requested == null) return null;
        String value = requested.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty() || value.equals("default") || value.equals("model default")) return null;
        if (!Arrays.asList("minimal", "low", "medium", "high", "xhigh").contains(value)) return null;
        String lower = model.toLowerCase(Locale.ROOT);
        if (lower.startsWith("gpt-6") ||
            lower.startsWith("gpt-5") ||
            lower.startsWith("o3") ||
            lower.startsWith("o4")) return value;
        return null;
    }

    static String testSuccess(String model, String reasoning) {
        return "Connected successfully.\nModel: " + model + "\nThinking: " + reasoning;
    }

    static Map<String,String> callback(String target, String expectedState) throws Exception {
        URI uri = new URI(target);
        if (uri.isAbsolute() || !"/auth/callback".equals(uri.getPath()) || uri.getRawQuery()==null || uri.getRawFragment()!=null) throw new Exception("Invalid callback");
        Map<String,String> params = new HashMap<>();
        for (String part:uri.getRawQuery().split("&",-1)) {
            String[] pair=part.split("=",2); String key=URLDecoder.decode(pair[0],"UTF-8"); String value=URLDecoder.decode(pair.length==2?pair[1]:"","UTF-8");
            if (params.containsKey(key)) throw new Exception("Duplicate parameter"); params.put(key,value);
        }
        String state=params.get("state");
        if (state==null || !MessageDigest.isEqual(state.getBytes(StandardCharsets.UTF_8), expectedState.getBytes(StandardCharsets.UTF_8))) throw new Exception("Invalid state");
        return params;
    }
    static JWTClaimsSet verify(SignedJWT jwt, RSAKey key, String client, String nonce, long now) throws Exception {
        if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm()) || jwt.getHeader().getKeyID()==null || !jwt.getHeader().getKeyID().equals(key.getKeyID())) throw new Exception("Invalid signing header");
        if (key.toRSAPublicKey().getModulus().bitLength()<2048 || !jwt.verify(new RSASSAVerifier(key.toRSAPublicKey()))) throw new Exception("Invalid signature");
        JWTClaimsSet c=jwt.getJWTClaimsSet();
        if (!"https://auth.openai.com".equals(c.getIssuer()) || !c.getAudience().contains(client)
            || (c.getAudience().size()>1 && !client.equals(c.getStringClaim("azp")))
            || c.getExpirationTime()==null || c.getExpirationTime().getTime()<=now-5000
            || c.getIssueTime()==null || c.getIssueTime().getTime()>now+5000
            || (c.getNotBeforeTime()!=null && c.getNotBeforeTime().getTime()>now+5000)
            || !nonce.equals(c.getStringClaim("nonce")) || c.getSubject()==null || c.getSubject().isEmpty()) throw new Exception("Invalid identity");
        return c;
    }
    static final class CompletedResponse {
        final String text, model;
        CompletedResponse(String text, String model) { this.text = text; this.model = model; }
    }
    static String completedText(String stream) throws Exception { return completedResponse(stream).text; }
    static CompletedResponse completedResponse(String stream) throws Exception {
        boolean complete = false;
        String model = "";
        StringBuilder text = new StringBuilder(), data = new StringBuilder();
        for (String line : (stream + "\n\n").split("\\r?\\n", -1)) {
            if (line.isEmpty()) {
                if (data.length() == 0) continue;
                String value = data.toString(); data.setLength(0);
                if (value.equals("[DONE]")) continue;
                JSONObject event = new JSONObject(value);
                String type = event.optString("type");
                if (type.equals("response.failed") || type.equals("response.incomplete") || type.equals("error"))
                    throw new Exception("Response failed");
                if (type.equals("response.output_text.delta")) {
                    text.append(event.optString("delta"));
                    if (text.length() > 16384) throw new Exception("Reply too long");
                }
                JSONObject response = event.optJSONObject("response");
                if (response != null && !response.optString("model").isEmpty()) model = response.getString("model");
                if (type.equals("response.completed")) {
                    complete = true;
                    if (text.length() == 0 && response != null) {
                        JSONArray output = response.optJSONArray("output");
                        if (output != null) for (int i = 0; i < output.length(); i++) {
                            JSONObject item = output.optJSONObject(i);
                            JSONArray content = item == null ? null : item.optJSONArray("content");
                            if (content != null) for (int j = 0; j < content.length(); j++) {
                                JSONObject part = content.optJSONObject(j);
                                if (part != null && "output_text".equals(part.optString("type"))) text.append(part.optString("text"));
                            }
                        }
                    }
                }
            } else if (line.startsWith("data:")) {
                if (data.length() > 0) data.append('\n');
                String value = line.substring(5);
                if (value.startsWith(" ")) value = value.substring(1);
                data.append(value);
            }
        }
        if (!complete || text.toString().trim().isEmpty() || text.length() > 16384) throw new Exception("Response incomplete");
        return new CompletedResponse(text.toString().trim(), model);
    }
}
