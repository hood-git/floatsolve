package com.mcode.floatsolve;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** Run with the app classes on an Android test device via app_process. */
public final class StreamTest {
    static String event(String delta) {
        return "data: {\"choices\":[{\"delta\":" + delta + "}]}\n\n";
    }

    static String piece(String token) {
        return event("{\"content\":" + JSONObject.quote(token) + "}");
    }

    static void check(String raw, boolean anthropic, String thought, String answer) throws Exception {
        StringBuilder progress = new StringBuilder();
        StringBuilder text = new StringBuilder();
        String value = ModelClient.readResponse(new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)),
                (thinking, token) -> (thinking ? progress : text).append(token), anthropic);
        if (!value.equals(answer) || !text.toString().equals(answer) || !progress.toString().equals(thought)) {
            throw new AssertionError(value + " vs " + answer + " / " + progress + " vs " + thought);
        }
    }

    public static void main(String[] args) throws Exception {
        String done = "data: [DONE]\n\n";
        check(event("{\"reasoning_content\":\"段1\",\"content\":null}") +
                event("{\"reasoning\":\"段2\",\"content\":\"4\"}") + done, false, "段1段2", "4");
        check(event("{\"reasoning_details\":[{\"type\":\"reasoning.summary\",\"summary\":\"检查\"}," +
                "{\"type\":\"reasoning.encrypted\",\"data\":\"opaque\"}]}") + piece("ok") + done, false, "检查", "ok");
        check("data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"摘要\"}}\n\n" +
                "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"signature_delta\",\"signature\":\"opaque\"}}\n\n" +
                "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"4\"}}\n\n" +
                "data: {\"type\":\"message_stop\"}\n\n", true, "摘要", "4");
        check("{\"choices\":[{\"message\":{\"reasoning_content\":\"检查\",\"content\":\"OK\"}}]}", false, "检查", "OK");
        check("{\"content\":[{\"type\":\"thinking\",\"thinking\":\"检查\"},{\"type\":\"text\",\"text\":\"OK\"}]}",
                true, "检查", "OK");
        String tagged = "<think>进度</think>结果";
        for (int i = 1; i < tagged.length(); i++) {
            check(piece(tagged.substring(0,i)) + piece(tagged.substring(i)) + done, false, "进度", "结果");
        }
        check(piece("<s") + piece("vg/>") + done, false, "", "<svg/>");
        check(piece("示例 <think>") + done, false, "", "示例 <think>");
        try {
            check(piece("<think>未完成") + done, false, "", "");
            throw new AssertionError("missing answer accepted");
        } catch (ModelClient.ModelException expected) {
            if (!expected.getMessage().contains("思考")) throw expected;
        }
        System.out.println("Stream tests passed");
    }
}
