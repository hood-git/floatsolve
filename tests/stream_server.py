"""Local test fixture. Use only with synthetic questions on a dedicated emulator."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import time


class Demo(BaseHTTPRequestHandler):
    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["content-length"])))
        messages = body["messages"]
        anthropic = self.path.endswith("/messages")
        prompt = body["system"] if anthropic else messages[0]["content"]
        text = messages[-1]["content"][-1]["text"]
        has_picture = any(
            item["type"] in ("image", "image_url") for m in messages
            if isinstance(m["content"], list) for item in m["content"]
        )
        assert all("示例进度" not in str(m.get("content")) for m in messages if m["role"] == "assistant")
        print("provider", "anthropic" if anthropic else "openai",
              "stream", body.get("stream"), "image", has_picture, "messages", len(messages),
              "core_prompt", "抓住用户问题的核心，如果是简单问题则进行简要回答，如果问题复杂需要阐述则围绕用户问题的核心进行阐述" in prompt,
              "history", any(m["role"] == "assistant" for m in messages), flush=True)
        if text == "error":
            self.send_error(503)
            return
        if text == "route":
            # Dedicated emulator fixtures. Never echo the credentials in the response or logs.
            expected = {
                "Vision-A": ("/v1/chat/completions", 2048, "Bearer sampleA", None),
                "Vision-B": ("/v1/messages", 1_000_000, None, "sampleB"),
            }
            actual = (self.path, body.get("max_tokens"), self.headers.get("Authorization"),
                      self.headers.get("x-api-key"))
            if expected.get(body.get("model")) != actual:
                self.send_error(400, "Unexpected profile")
                return
            print("profile OK", body["model"], body["max_tokens"], flush=True)
        if not body.get("stream") or text == "json":
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.end_headers()
            data = {"content": [{"type": "text", "text": "OK"}]} if anthropic else {
                "choices": [{"message": {"content": "OK"}}]}
            self.wfile.write(json.dumps(data).encode())
            return
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.end_headers()
        def event(data):
            line = "data: " + (data if isinstance(data, str) else json.dumps(data, ensure_ascii=False)) + "\n\n"
            self.wfile.write(line.encode())
            self.wfile.flush()
        if anthropic:
            event({"type": "message_start"})
        else:
            event({"choices": [{"delta": {"role": "assistant"}}]})
        pieces = ["**答案是 4。**", "\n\n把两个苹果和另外两个苹果放在一起，", "一共有四个苹果。"]
        if text == "route":
            pieces = [body["model"], " · 最大输出 {:,} Token".format(body["max_tokens"])]
        if text in ("five", "tools"):
            def progress(phrase):
                if anthropic:
                    event({"type": "content_block_delta", "delta": {"type": "thinking_delta", "thinking": phrase}})
                else:
                    event({"choices": [{"delta": {"reasoning_content": phrase}}]})
                time.sleep(0.65)
            for i, phrase in enumerate(["1. **分析请求**\n* **图片**：识别画面内容。",
                                        "\n\n2. **识别核心内容**\n* 查看图标和布局。",
                                        "\n\n3. **拆解图片细节**\n* 核对状态栏及应用名称。",
                                        "\n\n4. **综合回答**\n* 归纳主要特征。",
                                        "\n\n5. **调整语气和格式**\n* 简明说明图片内容。"]):
                if text == "tools" and i in (2, 4):
                    name = "read_image" if i == 2 else "recognize_text"
                    if anthropic:
                        event({"type": "content_block_start", "content_block": {"type": "server_tool_use", "name": name}})
                    else:
                        event({"choices": [{"delta": {"tool_calls": [{"index": 0, "id": "call_" + str(i),
                                "function": {"name": name}}]}}]})
                        event({"choices": [{"delta": {"tool_calls": [{"index": 0, "function": {"arguments": "{}"}}]}}]})
                    time.sleep(0.7)
                progress(phrase)
            pieces = ["这是一张**安卓手机的桌面截图**。", "上方是状态栏，下方排列着应用图标。"]
        if text in ("steps", "diagram"):
            for phrase in ["示例进度", "，读取图中标注。", "\n\n检查半径的标注", "是否与圆心对齐。",
                           "\n\n核对面积公式，", "将半径代入并注明单位。"]:
                if anthropic:
                    event({"type": "content_block_delta", "delta": {"type": "thinking_delta", "thinking": phrase}})
                else:
                    event({"choices": [{"delta": {"reasoning_content": phrase, "content": None}}]})
                time.sleep(1.1)
            pieces = ["半径为 2 厘米，", "面积为 " + r"\(4\pi\)" + " 平方厘米。"]
        if text == "tags":
            pieces = ["<thi", "nk>示例进度", "，检查单位。</th", "ink>完成。"]
        if text == "code":
            pieces = [
                "将 `LED_PIN` 设为输出模式，使用下面这条语句。\n\n",
                "`pinMode(LED_PIN, OUTPUT);`\n\n",
                "下面的 C 代码会打印变量 `a` 的值。\n\n```c\nint a",
                ' = 10;\nprintf("a = %d\\n", a);\n',
                "```\n\n| 模式 | 含义 |\n| --- | --- |\n| `INPUT` | 读取电平 |\n| `OUTPUT` | 输出电平 |"
            ]
        if text in ("swipe", "swipelive"):
            lines = [f"const int pin{i:02} = digitalRead(KEY_{i:02});     // 按键 {i:02} 的输入状态，保存本次读取值供下一次检测使用\n"
                     for i in range(1, 65)]
            pieces = ["横向滑动测试\n\n```arduino\n" + "".join(lines[:40])]
            pieces += lines[40:] if text == "swipelive" else ["".join(lines[40:])]
            pieces.append("```\n\n测试结束。")
        if text == "python":
            pieces = ["```python\n", "def describe(pin):\n", "    # 保留缩进\n",
                      '    print("Current pin configuration and selected mode for the connected LED:", pin)\n',
                      "```\n\n输出示例\n\n```text\nLED_PIN\n```"]
        if text == "table":
            pieces = [
                "在 ESP32（Arduino 编程框架）中，引脚模式通过 `pinMode(引脚, 模式);` 设置。常见模式如下。\n\n",
                "| 模式常量 | 中文含义 | 电平/电气特性 | 典型用途 |\n| :--- | :---",
                " | :--- | :--- |\n| `OUTPUT` | 普通输出 | 可主动输出高电平（3.3V）或低电平（0V），",
                "驱动能力有限。 | 点灯、输出数字信号 |\n",
                "| `INPUT` | 普通输入（浮空） | 高阻态，只读取外部电平。 | 读取传感器信号 |\n",
                "| `INPUT_PULLUP` | 上拉输入 | 启用内部上拉电阻。 | 读取按键 |\n\n",
                "示例：`pinMode(LED_PIN, OUTPUT);`"
            ]
        if text == "grid":
            pieces = [
                "**示例**\n\n项目 | 值 | 备注\n:--- | :---: | ---:\n",
                "电压 | $U=IR$ | **伏特**\n表达式 | `a | b` | A\\|B\n\n",
                "编号 | 第一列 | 第二列 | 第三列 | 第四列 | 第五列 | 第六列 | 第七列\n",
                "--- | --- | --- | --- | --- | --- | --- | ---\n",
                "数据 | 1 | 2 | 3 | 4 | 5 | 6 | 7\n\n",
                "```text\n| a | b |\n| --- | --- |\n```"
            ]
        if text == "math":
            pieces = [
                "放大电路的**性能指标**\n\n\\[\nA_v = \\fra",
                "c{v_o}{v_i}, \\quad R_i = \\frac{v_i}{i_i}, \\quad R_o = \\frac{v_t}{i_t}\n\\]\n\n",
                "1. **电压增益（放大倍数） \\(A_v = \\frac{v_o}{v_i}\\)**\n\n",
                "2. 输入电阻 $R_i$ 和输出电阻 $R_o$ 的单位为 $\\Omega$。\n\n",
                "其他示例\n$$x=\\frac{-b\\pm\\sqrt{b^2-4ac}}{2a}$$\n",
                "\\[\\int_0^1 x^2\\,dx = \\frac{1}{3}\\]\n",
                "行内代码 " + chr(96) + "\\(x^2\\)" + chr(96) + " 保留原文。"
            ]
        if text == "wide":
            pieces = [r"\[\begin{pmatrix}1&2\\3&4\end{pmatrix}\]",
                      r"$$" + " + ".join("x_{" + str(i) + "}" for i in range(30)) + "$$",
                      "\n\n<script>alert(1)</script>\n\n" + r"\(\unknowncommand{a}\)"]
        if text == "svg":
            pieces = [
                "```svg\n<sv",
                'g xmlns="http://www.w3.org/2000/svg" width="200" height="100" viewBox="0 0 200 100">\n',
                '  <text x="100" y="50" text-anchor="middle" dominant-baseline="middle"\n',
                '        font-size="48" font-family="sans-serif, \'Microsoft YaHei\', \'PingFang SC\'"\n',
                '        fill="#000">测试</text>\n</svg>\n```'
            ]
        if text == "diagram":
            pieces = [
                "**圆的面积**\n\n",
                '<svg viewBox="0 0 340 150"><defs><linearGradient id="g"><stop stop-color="#def"/>',
                '<stop offset="1" stop-color="#a4c6ff"/></linearGradient></defs>',
                '<circle cx="170" cy="75" r="70" fill="url(#g)" stroke="#285ff5" stroke-width="2"/>',
                '<path d="M170 75h70" stroke="#173166" stroke-width="2"/>',
                '<circle cx="170" cy="75" r="3"/><text x="200" y="64">r</text></svg>',
                "\n\n半径为 $r$ 时，面积为 \\(S=\\pi r^2\\)。"
            ]
        if text == "badsvg":
            pieces = ['```xml\n<svg viewBox="0 0 40 30"><text>未闭合</svg>\n```\n',
                      '后续文字应正常显示。']
        for piece in pieces:
            if anthropic:
                event({"type": "content_block_delta", "delta": {"type": "text_delta", "text": piece}})
            else:
                event({"choices": [{"delta": {"content": piece}}]})
            if text == "cut":
                return
            if text in ("swipe", "swipelive"):
                time.sleep(0.25 if text == "swipelive" else 0.05)
                continue
            time.sleep(0.7 if text in ("math", "wide", "svg", "diagram", "badsvg", "steps", "tags", "five", "tools", "table", "grid", "code", "python") else 2.5)
        event({"type": "message_stop"} if anthropic else "[DONE]")


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", 18765), Demo).serve_forever()
