"""xAI Responses API 를 흉내 내는 가짜 서버. 127.0.0.1 에서만 듣는다.

형식의 근거: https://docs.grok.com/developers/rest-api-reference/inference/responses
            https://docs.grok.com/developers/advanced-api-usage/troubleshooting-tool-call-ids
진짜 서버는 도구 답이 빠지거나 겹쳐도 200 을 주지만, 여기서는 시험이 알아채도록 400 으로 거절한다.
"""
import json
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def call(name, _id=None, **args):
    return {"type": "function_call", "name": name, "arguments": json.dumps(args, ensure_ascii=False), **({"call_id": _id} if _id else {})}


def say(text):
    return {"type": "message", "role": "assistant", "status": "completed", "content": [{"type": "output_text", "text": text, "annotations": []}]}


def wrong(body):
    """공식 문서의 규칙을 어긴 곳. 없으면 None"""
    if body.get("model") != "grok-4.7" or body.get("store") is not False or body.get("parallel_tool_calls") is not False:
        return "model, store, parallel_tool_calls"
    for t in body["tools"]:
        if t["type"] != "function" or t["parameters"]["type"] != "object" or not t["name"]:
            return "tools"
    asked = [i["call_id"] for i in body["input"] if i.get("type") == "function_call"]
    answered = [i["call_id"] for i in body["input"] if i.get("type") == "function_call_output"]
    if asked != answered or not all(isinstance(i["output"], str) for i in body["input"] if i.get("type") == "function_call_output"):
        return "call_id"
    return None


class FakeGrok(ThreadingHTTPServer):
    daemon_threads = True

    def __init__(self, *script):
        """script 의 하나는 답 하나이다. 목록이나 dict 는 output, 함수는 요청을 받아 output 을 주고, 숫자는 오류 번호, bytes 는 그대로 보낸다."""
        super().__init__(("127.0.0.1", 0), Handler)
        self.script, self.bodies, self.heads, self.n = list(script), [], [], 0
        self.hold = threading.Event()
        self.hold.set()
        self.url = f"http://127.0.0.1:{self.server_address[1]}/v1"
        threading.Thread(target=self.serve_forever, kwargs={"poll_interval": 0.02}, daemon=True).start()

    def close(self):
        self.hold.set()
        self.shutdown()
        self.server_close()

    def outputs(self):
        """우리 서버가 돌려준 도구 답을 차례로"""
        last = self.bodies[-1]["input"] if self.bodies else []
        return [json.loads(i["output"]) for i in last if i.get("type") == "function_call_output"]


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_args):
        pass

    def do_GET(self):
        self.server.heads.append(("GET", dict(self.headers)))
        self.send_error(500)

    def do_POST(self):
        s = self.server
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        s.heads.append((self.path, dict(self.headers)))
        s.bodies.append(body)
        turn = s.script.pop(0) if s.script else 500
        s.hold.wait(10)
        why = wrong(body)
        if why:
            turn = 400
            print("가짜 Grok 이 거절했다:", why)
        if callable(turn):
            turn = turn(body)
        if isinstance(turn, int):
            code, raw = turn, json.dumps({"error": f"made up; key {self.headers.get('Authorization')}"}).encode()
        elif isinstance(turn, bytes):
            code, raw = 200, turn
        else:
            out = [{"type": "reasoning", "id": f"rs_{s.n}", "summary": [], "encrypted_content": f"enc{s.n}"}]
            for i, item in enumerate(turn if isinstance(turn, list) else [turn]):
                extra = {"id": f"fc_{s.n}_{i}", "status": "completed"} if item["type"] == "function_call" else {}
                out.append({"call_id": f"call-{s.n}-{i}", **extra, **item} if extra else item)
            s.n += 1
            code, raw = 200, json.dumps({"id": "r", "object": "response", "status": "completed", "output": out, "usage": {
                "input_tokens": 1000, "input_tokens_details": {"cached_tokens": 400}, "output_tokens": 50,
                "output_tokens_details": {"reasoning_tokens": 20}, "cost_in_usd_ticks": 25_000_000}}).encode()
        try:
            self.send_response(code)
            if code == 302:
                self.send_header("Location", s.url + "/elsewhere")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)
        except OSError:
            pass
