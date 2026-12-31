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
                (kind, token) -> (kind == ModelClient.Kind.THOUGHT ? progress : text).append(token), anthropic);
        if (!value.equals(answer) || !text.toString().equals(answer) || !progress.toString().equals(thought)) {
            throw new AssertionError(value + " vs " + answer + " / " + progress + " vs " + thought);
        }
    }

    static void timeline(String raw, boolean anthropic, String expected) throws Exception {
        ProgressStep.Builder builder = new ProgressStep.Builder();
        String answer = ModelClient.readResponse(new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)),
                (kind, text) -> {
                    if (kind != ModelClient.Kind.ANSWER) builder.append(kind == ModelClient.Kind.TOOL, text);
                }, anthropic);
        String saved = ProgressStep.encode(builder.snapshot());
        StringBuilder actual = new StringBuilder();
        for (ProgressStep row : ProgressStep.decode(saved, "")) {
            actual.append(row.tool ? "|" + row.text + "|" : ThoughtText.clean(row.text));
        }
        if (!expected.equals(actual.toString()) || !"OK".equals(answer)) {
            throw new AssertionError("Unexpected activity sequence: " + actual + " / " + answer);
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
        timeline(event("{\"content\":[{\"type\":\"thinking\",\"text\":\"先\"}," +
                "{\"type\":\"text\",\"text\":\"OK\"},{\"type\":\"thinking\",\"text\":\"后\"}]}") + done,
                false, "先");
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
        String five = "1. **分析请求**\n* **图片**：检查。\n\n2. **识别**\n\n3. 拆解\n\n4. 综合\n\n5. 调整";
        if (ProgressStep.decode(null, five).size() != 1) throw new AssertionError("legacy history");
        String clean = "1. 分析请求\n图片：检查。\n\n2. 识别\n\n3. 拆解\n\n4. 综合\n\n5. 调整";
        if (!ThoughtText.clean(five).equals(clean)) throw new AssertionError(ThoughtText.clean(five));
        String style = "> ### **标题**\n- __内容__ *斜体* ~~文字~~ [出处](https://test)\n2 * 3 = 6, x_i, `a**b`";
        if (!ThoughtText.clean(style).equals("标题\n内容 斜体 文字 出处\n2 * 3 = 6, x_i, a**b")) {
            throw new AssertionError(ThoughtText.clean(style));
        }
        String a = event("{\"reasoning_content\":\"**A**\"}");
        String b = event("{\"reasoning_content\":\"B\"}");
        String run = event("{\"tool_calls\":[{\"index\":0,\"function\":{\"name\":\"read_image\"}}]}");
        String argsOnly = event("{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"{}\"}}]}");
        timeline(a + b + run + argsOnly + b + a + run + a + piece("OK") + b + done, false,
                "AB|请求调用 read_image|BA|请求调用 read_image|A");
        timeline(piece("<think>A</think>") + piece("<think>B</think>OK") + done, false, "AB");
        timeline("{\"content\":[{\"type\":\"thinking\",\"thinking\":\"A\"},{\"type\":\"server_tool_use\"," +
                "\"name\":\"search\"},{\"type\":\"thinking\",\"thinking\":\"B\"},{\"type\":\"text\",\"text\":\"OK\"}]}",
                true, "A|服务端调用 search|B");
        timeline("data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"A\"}}\n\n" +
                "data: {\"type\":\"content_block_start\",\"content_block\":{\"type\":\"tool_use\",\"name\":\"read\"}}\n\n" +
                "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"B\"}}\n\n" +
                "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"OK\"}}\n\n" +
                "data: {\"type\":\"message_stop\"}\n\n", true, "A|请求调用 read|B");
        System.out.println("Stream, timeline, history and Markdown tests passed");
    }
}
