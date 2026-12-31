package com.mcode.floatsolve;

import android.graphics.Bitmap;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import javax.net.ssl.SSLException;

public final class ModelClient {
    private static final int CONNECT_TIMEOUT_MS = 20000;
    private static final int READ_TIMEOUT_MS = 120000;

    public static final class Turn {
        public final String role;
        public final String text;
        public final boolean withImage;

        public Turn(String role, String text, boolean withImage) {
            this.role = role;
            this.text = text;
            this.withImage = withImage;
        }
    }

    public static final class ModelException extends Exception {
        public ModelException(String message) {
            super(message);
        }
    }

    private ModelClient() {
    }

    interface Listener {
        void onText(boolean thought, String text);
    }

    public static String solve(Prefs.ModelConfig cfg, List<Turn> turns, Bitmap image, Listener listener)
            throws ModelException {
        return request(cfg, turns, image, listener, listener != null);
    }

    private static String request(Prefs.ModelConfig cfg, List<Turn> turns, Bitmap image, Listener listener,
                                  boolean streaming) throws ModelException {
        if (cfg == null || !cfg.isConfigured()) {
            throw new ModelException("模型尚未配置完整，请填写 API 地址和模型名称。");
        }
        String provider = "anthropic".equals(cfg.provider) ? "anthropic" : "openai";
        String imageBase64 = null;
        if (image != null) {
            imageBase64 = encodeJpeg(image);
        }

        JSONObject body;
        String endpoint;
        try {
            if ("anthropic".equals(provider)) {
                endpoint = anthropicEndpoint(cfg.baseUrl);
                body = buildAnthropicBody(cfg, turns, imageBase64);
            } else {
                endpoint = openAiEndpoint(cfg.baseUrl);
                body = buildOpenAiBody(cfg, turns, imageBase64);
            }
            if (streaming) body.put("stream", true);
        } catch (JSONException e) {
            throw new ModelException("构造模型请求失败：" + safeMessage(e));
        }

        HttpURLConnection conn = null;
        try {
            URL url = new URL(endpoint);
            String protocol = url.getProtocol();
            if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol)) {
                throw new ModelException("API 地址必须以 http:// 或 https:// 开头。");
            }
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", !streaming ? "application/json" : "text/event-stream, application/json");
            conn.setRequestProperty("Accept-Encoding", "identity");
            conn.setRequestProperty("User-Agent", AppConfig.USER_AGENT);

            String key = cfg.apiKey == null ? "" : cfg.apiKey.trim();
            if ("anthropic".equals(provider)) {
                if (!key.isEmpty()) {
                    conn.setRequestProperty("x-api-key", key);
                }
                conn.setRequestProperty("anthropic-version", "2023-06-01");
            } else if (!key.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + key);
            }

            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            OutputStream os = conn.getOutputStream();
            try {
                os.write(payload);
                os.flush();
            } finally {
                try {
                    os.close();
                } catch (IOException ignored) {
                }
            }

            int code = conn.getResponseCode();
            InputStream stream = (code >= 200 && code < 300)
                    ? conn.getInputStream() : conn.getErrorStream();
            if (code < 200 || code >= 300) {
                String error = extractErrorMessage(readAll(stream));
                // Only retry an explicit rejection, never replay a partially generated answer.
                String reason = error.toLowerCase(java.util.Locale.ROOT);
                if (streaming && (code == 400 || code == 422)
                        && (reason.contains("stream") || reason.contains("流式"))
                        && (reason.contains("not support") || reason.contains("unsupported")
                        || reason.contains("not allowed") || reason.contains("不支持"))) {
                    conn.disconnect();
                    return request(cfg, turns, image, listener, false);
                }
                throw new ModelException(httpError(code, error));
            }
            String text = readResponse(stream, listener, "anthropic".equals(provider));
            if (text == null || text.trim().isEmpty()) {
                throw new ModelException("模型返回了空内容，请检查模型是否支持图片输入。");
            }
            return text.trim();
        } catch (ModelException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new ModelException("请求超时，请检查网络或模型服务是否响应过慢。");
        } catch (UnknownHostException e) {
            throw new ModelException("无法解析接口域名，请检查 API 地址和网络连接。");
        } catch (ConnectException e) {
            throw new ModelException("无法连接模型接口，请检查 API 地址、端口或网络。");
        } catch (SSLException e) {
            throw new ModelException("HTTPS 安全连接失败，请检查接口地址或证书配置。");
        } catch (IOException e) {
            throw new ModelException("网络请求失败：" + safeMessage(e));
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    // Read UTF-8 incrementally even if a compatible endpoint omits the SSE content type.
    // Non-streaming endpoints may return a regular JSON response for the same request.
    static String readResponse(InputStream stream, Listener listener, boolean anthropic)
            throws IOException, ModelException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            ReplyStream result = new ReplyStream(listener);
            StringBuilder data = new StringBuilder();
            boolean sawEvent = false;
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("\uFEFF")) line = line.substring(1);
                if (!sawEvent && line.trim().startsWith("{")) {
                    StringBuilder json = new StringBuilder(line);
                    while ((line = reader.readLine()) != null) json.append('\n').append(line);
                    String raw = json.toString();
                    result.content(anthropic ? parseAnthropicResponse(raw, result) : parseOpenAiResponse(raw, result));
                    return result.finish();
                }
                if (line.startsWith("data:")) {
                    sawEvent = true;
                    if (data.length() > 0) data.append('\n');
                    data.append(line.substring(5).trim());
                } else if (line.isEmpty() && data.length() > 0) {
                    if (consumeEvent(data.toString(), result, anthropic)) return result.finish();
                    data.setLength(0);
                }
            }
            if (data.length() > 0 && consumeEvent(data.toString(), result, anthropic)) {
                return result.finish();
            }
            if (sawEvent) throw new ModelException("回复中断，请重试。");
            throw new ModelException("模型没有返回可读取的内容。");
        }
    }

    private static boolean consumeEvent(String raw, ReplyStream result, boolean anthropic) throws ModelException {
        if ("[DONE]".equals(raw)) return true;
        try {
            JSONObject event = new JSONObject(raw);
            if (event.has("error") && !event.isNull("error")) {
                throw new ModelException(extractErrorMessage(raw));
            }
            String piece = "";
            boolean done = false;
            if (anthropic) {
                String type = event.optString("type");
                if ("message_stop".equals(type)) return true;
                JSONObject delta = event.optJSONObject("delta");
                JSONObject block = event.optJSONObject("content_block");
                if ("content_block_delta".equals(type) && delta != null &&
                        "text_delta".equals(delta.optString("type"))) {
                    piece = delta.optString("text", "");
                } else if ("content_block_start".equals(type) && block != null &&
                        "text".equals(block.optString("type"))) {
                    piece = block.optString("text", "");
                } else if ("content_block_delta".equals(type) && delta != null &&
                        "thinking_delta".equals(delta.optString("type"))) {
                    result.thought(delta.opt("thinking"));
                } else if ("content_block_start".equals(type) && block != null &&
                        "thinking".equals(block.optString("type"))) {
                    result.thought(block.opt("thinking"));
                }
            } else {
                JSONArray choices = event.optJSONArray("choices");
                JSONObject first = choices == null ? null : choices.optJSONObject(0);
                if (first == null) return false;
                JSONObject delta = first.optJSONObject("delta");
                if (delta == null) delta = first.optJSONObject("message");
                readThought(delta, result);
                Object content = delta == null ? first.opt("text") : delta.opt("content");
                if (content instanceof String) piece = (String) content;
                if (content instanceof JSONArray) {
                    JSONArray parts = (JSONArray) content;
                    StringBuilder text = new StringBuilder();
                    for (int i = 0; i < parts.length(); i++) {
                        JSONObject part = parts.optJSONObject(i);
                        if (part != null && !thoughtPart(part, result) && part.opt("text") instanceof String) {
                            text.append(part.optString("text"));
                        } else if (parts.opt(i) instanceof String) {
                            text.append(parts.optString(i));
                        }
                    }
                    piece = text.toString();
                }
                done = !first.isNull("finish_reason") && !first.optString("finish_reason").isEmpty();
            }
            result.content(piece);
            return done;
        } catch (JSONException e) {
            throw new ModelException("无法读取模型的流式回复。");
        }
    }

    // Accept only text exposed by the API, never signatures or opaque reasoning tokens.
    private static void readThought(JSONObject message, ReplyStream result) {
        if (message == null) return;
        for (String key : new String[]{"reasoning_content", "reasoning", "reasoning_text", "thinking"}) {
            if (result.thought(message.opt(key))) return;
        }
        JSONArray details = message.optJSONArray("reasoning_details");
        if (details == null) return;
        for (int i = 0; i < details.length(); i++) {
            JSONObject item = details.optJSONObject(i);
            if (item == null) continue;
            String type = item.optString("type");
            if ("reasoning.text".equals(type)) result.thought(item.opt("text"));
            if ("reasoning.summary".equals(type)) result.thought(item.opt("summary"));
        }
    }

    private static boolean thoughtPart(JSONObject part, ReplyStream result) {
        String type = part.optString("type");
        if ("thinking".equals(type) || "reasoning".equals(type) || "reasoning_text".equals(type)
                || "reasoning_content".equals(type) || "summary_text".equals(type)) {
            if (!result.thought(part.opt("text"))) readThought(part, result);
            return true;
        }
        return "redacted_thinking".equals(type);
    }

    public static String testConnection(Prefs.ModelConfig cfg) throws ModelException {
        Prefs.ModelConfig test = new Prefs.ModelConfig();
        test.provider = cfg.provider;
        test.baseUrl = cfg.baseUrl;
        test.apiKey = cfg.apiKey;
        test.model = cfg.model;
        test.maxTokens = 64;
        test.systemPrompt = "你是一个连接测试助手，请严格按用户要求回复。";
        java.util.ArrayList<Turn> turns = new java.util.ArrayList<>();
        turns.add(new Turn("user", "请只回复：连接成功", false));
        return solve(test, turns, null, null);
    }

    private static JSONObject buildOpenAiBody(Prefs.ModelConfig cfg, List<Turn> turns,
                                              String imageBase64) throws JSONException {
        JSONObject body = new JSONObject();
        body.put("model", cfg.model.trim());
        body.put("temperature", 0.2);
        body.put("max_tokens", clampTokens(cfg.maxTokens));

        JSONArray messages = new JSONArray();
        JSONObject system = new JSONObject();
        system.put("role", "system");
        system.put("content", cfg.systemPrompt);
        messages.put(system);

        for (Turn turn : turns) {
            JSONObject msg = new JSONObject();
            if ("assistant".equals(turn.role)) {
                msg.put("role", "assistant");
                msg.put("content", turn.text);
            } else {
                msg.put("role", "user");
                JSONArray content = new JSONArray();
                if (turn.withImage && imageBase64 != null) {
                    JSONObject imageUrl = new JSONObject();
                    imageUrl.put("url", "data:image/jpeg;base64," + imageBase64);
                    JSONObject imagePart = new JSONObject();
                    imagePart.put("type", "image_url");
                    imagePart.put("image_url", imageUrl);
                    content.put(imagePart);
                }
                JSONObject textPart = new JSONObject();
                textPart.put("type", "text");
                textPart.put("text", turn.text);
                content.put(textPart);
                msg.put("content", content);
            }
            messages.put(msg);
        }
        body.put("messages", messages);
        return body;
    }

    private static JSONObject buildAnthropicBody(Prefs.ModelConfig cfg, List<Turn> turns,
                                                 String imageBase64) throws JSONException {
        JSONObject body = new JSONObject();
        body.put("model", cfg.model.trim());
        body.put("max_tokens", clampTokens(cfg.maxTokens));
        body.put("system", cfg.systemPrompt);

        JSONArray messages = new JSONArray();
        for (Turn turn : turns) {
            JSONObject msg = new JSONObject();
            if ("assistant".equals(turn.role)) {
                msg.put("role", "assistant");
                msg.put("content", turn.text);
            } else {
                msg.put("role", "user");
                JSONArray content = new JSONArray();
                if (turn.withImage && imageBase64 != null) {
                    JSONObject source = new JSONObject();
                    source.put("type", "base64");
                    source.put("media_type", "image/jpeg");
                    source.put("data", imageBase64);
                    JSONObject imagePart = new JSONObject();
                    imagePart.put("type", "image");
                    imagePart.put("source", source);
                    content.put(imagePart);
                }
                JSONObject textPart = new JSONObject();
                textPart.put("type", "text");
                textPart.put("text", turn.text);
                content.put(textPart);
                msg.put("content", content);
            }
            messages.put(msg);
        }
        body.put("messages", messages);
        return body;
    }

    private static String parseOpenAiResponse(String responseBody, ReplyStream result) throws ModelException {
        try {
            JSONObject root = new JSONObject(responseBody);
            JSONArray choices = root.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                throw new ModelException("模型响应格式异常：缺少 choices。"
                        + suffix(extractErrorMessage(responseBody)));
            }
            JSONObject first = choices.optJSONObject(0);
            if (first == null) {
                throw new ModelException("模型响应格式异常：choices 为空。");
            }
            JSONObject message = first.optJSONObject("message");
            if (message == null) {
                String text = first.optString("text", "");
                if (!text.isEmpty()) {
                    return text;
                }
                throw new ModelException("模型响应格式异常：缺少 message。");
            }
            readThought(message, result);
            Object content = message.opt("content");
            if (content instanceof String) {
                return (String) content;
            }
            if (content instanceof JSONArray) {
                StringBuilder sb = new StringBuilder();
                JSONArray parts = (JSONArray) content;
                for (int i = 0; i < parts.length(); i++) {
                    Object part = parts.opt(i);
                    if (part instanceof JSONObject) {
                        if (thoughtPart((JSONObject) part, result)) continue;
                        String t = ((JSONObject) part).optString("text", "");
                        if (!t.isEmpty()) {
                            if (sb.length() > 0) {
                                sb.append('\n');
                            }
                            sb.append(t);
                        }
                    } else if (part instanceof String) {
                        sb.append((String) part);
                    }
                }
                if (sb.length() > 0) {
                    return sb.toString();
                }
            }
            throw new ModelException("模型返回了空内容，请检查模型是否支持图片输入。");
        } catch (JSONException e) {
            throw new ModelException("解析模型响应失败：" + safeMessage(e)
                    + snippetSuffix(responseBody));
        }
    }

    private static String parseAnthropicResponse(String responseBody, ReplyStream result) throws ModelException {
        try {
            JSONObject root = new JSONObject(responseBody);
            JSONArray content = root.optJSONArray("content");
            if (content == null) {
                throw new ModelException("模型响应格式异常：缺少 content。");
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < content.length(); i++) {
                JSONObject block = content.optJSONObject(i);
                if (block == null) {
                    continue;
                }
                if (thoughtPart(block, result)) continue;
                if ("text".equals(block.optString("type"))) {
                    String t = block.optString("text", "");
                    if (!t.isEmpty()) {
                        if (sb.length() > 0) {
                            sb.append('\n');
                        }
                        sb.append(t);
                    }
                } else if ("error".equals(block.optString("type"))) {
                    String msg = block.optString("error", block.optString("message", "模型返回错误"));
                    throw new ModelException(msg);
                }
            }
            return sb.toString();
        } catch (JSONException e) {
            throw new ModelException("解析模型响应失败：" + safeMessage(e)
                    + snippetSuffix(responseBody));
        }
    }

    private static String openAiEndpoint(String base) {
        String b = trimBase(base);
        if (b.endsWith("/chat/completions")) {
            return b;
        }
        return b + "/chat/completions";
    }

    private static String anthropicEndpoint(String base) {
        String b = trimBase(base);
        if (b.endsWith("/v1/messages") || b.endsWith("/messages")) {
            return b;
        }
        if (b.endsWith("/v1")) {
            return b + "/messages";
        }
        return b + "/v1/messages";
    }

    private static String trimBase(String base) {
        String b = base == null ? "" : base.trim();
        while (b.endsWith("/")) {
            b = b.substring(0, b.length() - 1);
        }
        return b;
    }

    public static String encodeJpeg(Bitmap source) throws ModelException {
        Bitmap prepared = null;
        try {
            int w = source.getWidth();
            int h = source.getHeight();
            int maxSide = Math.max(w, h);
            float scale = Math.min(1f, 1600f / (float) Math.max(1, maxSide));
            prepared = scale < 1f
                    ? Bitmap.createScaledBitmap(source,
                    Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)), true)
                    : source;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!prepared.compress(Bitmap.CompressFormat.JPEG, 84, out)) {
                throw new ModelException("图片压缩失败，请重新截屏。");
            }
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } finally {
            if (prepared != null && prepared != source) {
                prepared.recycle();
            }
        }
    }

    private static int clampTokens(int tokens) {
        if (tokens < 128) {
            return 128;
        }
        if (tokens > 8192) {
            return 8192;
        }
        return tokens;
    }

    private static String readAll(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[8192];
        int n;
        try {
            while ((n = reader.read(buf)) != -1) {
                sb.append(buf, 0, n);
            }
        } finally {
            try {
                reader.close();
            } catch (IOException ignored) {
            }
        }
        return sb.toString();
    }

    private static String extractErrorMessage(String body) {
        if (body == null || body.trim().isEmpty()) {
            return "";
        }
        try {
            JSONObject root = new JSONObject(body);
            JSONObject error = root.optJSONObject("error");
            if (error != null) {
                String message = error.optString("message", "");
                if (!message.isEmpty()) {
                    return message;
                }
                String code = error.optString("code", "");
                if (!code.isEmpty()) {
                    return code;
                }
            }
            String message = root.optString("message", "");
            if (!message.isEmpty()) {
                return message;
            }
        } catch (JSONException ignored) {
        }
        String compact = body.replaceAll("\\s+", " ").trim();
        if (compact.length() > 240) {
            compact = compact.substring(0, 240) + "…";
        }
        return compact;
    }

    private static String httpError(int code, String detail) {
        String prefix;
        if (code == 400) {
            prefix = "请求参数有误 (400)";
        } else if (code == 401) {
            prefix = "API Key 无效或未授权 (401)";
        } else if (code == 403) {
            prefix = "没有权限访问该模型 (403)";
        } else if (code == 404) {
            prefix = "接口地址或模型名称有误 (404)";
        } else if (code == 413) {
            prefix = "请求内容过大 (413)，请降低截图分辨率或减少上下文";
        } else if (code == 429) {
            prefix = "请求过于频繁或额度不足 (429)";
        } else if (code >= 500) {
            prefix = "模型服务暂时不可用 (" + code + ")";
        } else {
            prefix = "模型接口返回错误 (" + code + ")";
        }
        if (detail != null && !detail.isEmpty()) {
            return prefix + "：" + detail;
        }
        return prefix + "。";
    }

    private static String suffix(String s) {
        return s == null || s.isEmpty() ? "" : " " + s;
    }

    private static String snippetSuffix(String body) {
        if (body == null || body.trim().isEmpty()) {
            return "";
        }
        String compact = body.replaceAll("\\s+", " ").trim();
        if (compact.length() > 160) {
            compact = compact.substring(0, 160) + "…";
        }
        return "（响应片段：" + compact + "）";
    }

    private static String safeMessage(Throwable t) {
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }
}
