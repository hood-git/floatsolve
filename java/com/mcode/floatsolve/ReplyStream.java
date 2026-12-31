package com.mcode.floatsolve;

/** Route provider-supplied progress separately from the answer, including split tag boundaries. */
final class ReplyStream {
    private final ModelClient.Listener listener;
    private final StringBuilder answer = new StringBuilder();
    private static final String OPEN = "<think>", CLOSE = "</think>";
    private String pending = "";
    private boolean prefix = true, inside, receivedThought, receivedTool;
    private final java.util.Set<String> calls = new java.util.HashSet<>();

    ReplyStream(ModelClient.Listener listener) {
        this.listener = listener;
    }

    boolean thought(Object value) {
        if (!(value instanceof String) || ((String) value).isEmpty()) return false;
        if (answer.length() != 0) return true;
        receivedThought = true;
        if (!((String) value).trim().isEmpty()) calls.clear();
        if (listener != null) listener.onText(ModelClient.Kind.THOUGHT, (String) value);
        return true;
    }

    // Display only a reported name. This client never runs commands or passes arguments on.
    void tool(Object value, String index, boolean server) {
        if (answer.length() != 0 || !(value instanceof String)) return;
        String name = ((String) value).trim();
        if (name.isEmpty() || (index != null && !calls.add(index))) return;
        receivedTool = true;
        if (listener != null) listener.onText(ModelClient.Kind.TOOL, (server ? "服务端调用 " : "请求调用 ") + name);
    }

    void content(String piece) {
        if (piece.isEmpty()) return;
        String text = pending + piece;
        pending = "";
        while (prefix || inside) {
            if (prefix) {
                // Recognize a leading block only. Code samples later in the answer stay untouched.
                int start = 0;
                while (start < text.length() && Character.isWhitespace(text.charAt(start))) start++;
                String trimmed = text.substring(start);
                if (trimmed.length() < OPEN.length() && OPEN.startsWith(trimmed)) {
                    pending = trimmed;
                    return;
                }
                prefix = false;
                if (trimmed.startsWith(OPEN)) {
                    inside = true;
                    text = trimmed.substring(OPEN.length());
                }
            }
            if (inside) {
                int end = text.indexOf(CLOSE);
                if (end < 0) {
                    int len = Math.min(text.length(), CLOSE.length() - 1);
                    while (len > 0 && !text.endsWith(CLOSE.substring(0, len))) len--;
                    pending = text.substring(text.length() - len);
                    thought(text.substring(0, text.length() - len));
                    return;
                }
                thought(text.substring(0, end));
                inside = false;
                // A second leading tagged block can arrive in the same or a later packet.
                prefix = true;
                text = text.substring(end + CLOSE.length());
            }
        }
        if (!text.isEmpty()) {
            answer.append(text);
            if (listener != null) listener.onText(ModelClient.Kind.ANSWER, text);
        }
    }

    String finish() throws ModelClient.ModelException {
        if (inside) thought(pending);
        else if (prefix) answer.append(pending);
        String body = answer.toString();
        if (receivedTool && body.trim().isEmpty()) {
            throw new ModelClient.ModelException("接口返回了工具调用，但没有返回回答。应用不会在手机上执行指令。");
        }
        if (receivedThought && body.trim().isEmpty()) {
            throw new ModelClient.ModelException("模型仅返回了思考内容，请在高级设置中调大最大输出长度后重试。");
        }
        return body;
    }
}
