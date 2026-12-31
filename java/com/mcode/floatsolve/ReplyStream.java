package com.mcode.floatsolve;

/** Route provider-supplied progress separately from the answer, including split tag boundaries. */
final class ReplyStream {
    private final ModelClient.Listener listener;
    private final StringBuilder answer = new StringBuilder();
    private static final String OPEN = "<think>", CLOSE = "</think>";
    private String pending = "";
    private boolean prefix = true, inside, receivedThought;

    ReplyStream(ModelClient.Listener listener) {
        this.listener = listener;
    }

    boolean thought(Object value) {
        if (!(value instanceof String) || ((String) value).isEmpty()) return false;
        receivedThought = true;
        if (listener != null) listener.onText(true, (String) value);
        return true;
    }

    void content(String piece) {
        if (piece.isEmpty()) return;
        String text = pending + piece;
        pending = "";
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
            text = text.substring(end + CLOSE.length());
        }
        if (!text.isEmpty()) {
            answer.append(text);
            if (listener != null) listener.onText(false, text);
        }
    }

    String finish() throws ModelClient.ModelException {
        if (inside) thought(pending);
        else if (prefix) answer.append(pending);
        String body = answer.toString();
        if (receivedThought && body.trim().isEmpty()) {
            throw new ModelClient.ModelException("模型仅返回了思考内容，请在高级设置中调大最大输出长度后重试。");
        }
        return body;
    }
}
