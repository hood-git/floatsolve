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
        print("provider", "anthropic" if anthropic else "openai",
              "stream", body.get("stream"), "image", has_picture, "messages", len(messages),
              "core_prompt", "抓住用户问题的核心，如果是简单问题则进行简要回答，如果问题复杂需要阐述则围绕用户问题的核心进行阐述" in prompt,
              "history", any(m["role"] == "assistant" for m in messages), flush=True)
        if text == "error":
            self.send_error(503)
            return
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
        for piece in ["**答案是 4。**", "\n\n把两个苹果和另外两个苹果放在一起，", "一共有四个苹果。"]:
            if anthropic:
                event({"type": "content_block_delta", "delta": {"type": "text_delta", "text": piece}})
            else:
                event({"choices": [{"delta": {"content": piece}}]})
            if text == "cut":
                return
            time.sleep(2.5)
        event({"type": "message_stop"} if anthropic else "[DONE]")


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", 18765), Demo).serve_forever()
