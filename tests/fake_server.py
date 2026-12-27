#!/usr/bin/env python3
"""폰adb 서버의 JSON 형식을 흉내 내는 가짜 서버. 127.0.0.1 에서만 듣고, 봇이나 폰에는 아무것도 보내지 않는다.

쓰는 법: python3 tests/fake_server.py [포트]     (기본 18790)
앱이 기대하는 서버의 JSON 형식을 보여 주는 본보기이기도 하다.
/fake/* 는 시험이 상황을 만들 때만 쓰는 주소다.
  POST /fake/step {"text"}   POST /fake/confirm {"device","risk","what"}   POST /fake/result {"text"}
  POST /fake/set {"bot": "off|ready|working|blocked", "drop_replies": 횟수}   GET /fake/log
지난 대화는 지어낸 말로 시작하고, 받은 요청과 /fake/result 의 답이 뒤에 붙는다. 답이 "-"면 마지막 요청을 뺀다.
한 쪽은 일하는 동안 들린 말(heard)을 빼고 40개까지다. 진짜 서버의 256KB 제한 대신 모두 합쳐 46개에서도 끊는다.
"""
import base64
import binascii
import hashlib
import json
import secrets
import subprocess
import sys
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qsl, urlsplit

OPENSSL = "/usr/bin/openssl"
RISKS = {"money": "결제·송금", "security": "보안·계정", "delete": "삭제", "send": "보내기"}
DEVICES = ("s23", "s9")
CONFIRM_SECS = 120
STOP_SECS = 300
PAGE, PAGE_ALL = 40, 46
HEARD = {12: 4, 40: 2, 46: 5}             # 이 번호의 질문 뒤에 이어진 들린 말의 수. 12번 뒤의 넷은 쪽 경계에 걸친다.


def made_up_talk():
    out, n = [], 0
    for i in range(50):
        at, ask = 1766700000 + i * 3600, i % 2 == 0
        text = f"지어낸 질문 {i}" if ask else f"지어낸 답 {i}입니다. " + "길게 이어지는 설명입니다. " * (i % 7)
        out.append({"id": f"t{i}", "at": at, "mine": ask, "text": text, "heard": False})
        for k in range(HEARD.get(i, 0)):
            out.append({"id": f"h{n}", "at": at + 60 * (k + 1), "mine": True, "text": f"지어낸 들린 말 {n}", "heard": True})
            n += 1
    return out


def allow_text(c):
    return "\n".join(("phoneadb-allow-v1", c["device"], c["id"], c["risk"], c["what"]))


def is_p256(der):
    out = subprocess.run([OPENSSL, "pkey", "-pubin", "-inform", "DER", "-noout", "-text"], input=der, capture_output=True)
    return out.returncode == 0 and b"prime256v1" in out.stdout


def verify(der, text, sig):
    try:
        raw = base64.b64decode(sig, validate=True)
    except (TypeError, ValueError, binascii.Error):
        return False
    with tempfile.TemporaryDirectory() as d:
        pem = subprocess.run([OPENSSL, "pkey", "-pubin", "-inform", "DER"], input=der, capture_output=True).stdout
        for name, data in (("pub", pem), ("sig", raw)):
            with open(f"{d}/{name}", "wb") as f:
                f.write(data)
        out = subprocess.run([OPENSSL, "dgst", "-sha256", "-verify", f"{d}/pub", "-signature", f"{d}/sig"],
                             input=text.encode(), capture_output=True)
        return out.returncode == 0


class Desk:
    def __init__(self, clock):
        self.clock, self.lock = clock, threading.RLock()
        self.bot, self.steps, self.stop_at, self.card, self.result = "ready", [], None, None, None
        self.rids, self.keys, self.drop = set(), {}, 0
        self.requests, self.voices, self.answers, self.stops, self.reads = [], [], [], 0, 0
        self.talk = made_up_talk()

    def live(self):
        if self.card and self.clock() - self.card["at"] >= CONFIRM_SECS:
            self.card = None
        return self.card

    def state(self, _d):
        self.reads += 1
        c, card = self.live(), None
        if c:
            card = {k: c[k] for k in ("id", "what", "risk", "app", "device")}
            card.update(risk_ko=RISKS[c["risk"]], left=int(CONFIRM_SECS - (self.clock() - c["at"])),
                        finger=c["device"] in self.keys)
        stop = self.stop_at is not None and self.clock() - self.stop_at < STOP_SECS
        return 200, {"ok": True, "bot": self.bot, "working": self.bot == "working", "steps": self.steps, "stop": stop,
                     "confirm": card, "result": self.result}

    def history(self, d):
        end = len(self.talk)
        if d.get("before"):
            end = next((i for i, x in enumerate(self.talk) if x["id"] == d["before"]), None)
        if end is None:
            return 409, {"error": "이어서 볼 자리를 찾지 못했습니다. 지난 대화를 다시 열어 주세요."}
        start, said = end, 0
        while start > 0 and end - start < PAGE_ALL and said + (not self.talk[start - 1]["heard"]) <= PAGE:
            start -= 1
            said += not self.talk[start]["heard"]
        return 200, {"ok": True, "items": self.talk[start:end], "more": start > 0}

    def say(self, text, mine, heard=False):
        self.talk.append({"id": secrets.token_hex(4), "at": int(self.clock()), "mine": mine, "text": text, "heard": heard})

    def request(self, d):
        text, rid = d.get("text"), d.get("rid")
        if not isinstance(text, str) or not text.strip():
            return 400, {"ok": False, "error": "요청을 적어 주세요."}
        if not isinstance(rid, str) or not 0 < len(rid) <= 64:
            return 400, {"ok": False, "error": "rid 형식이 맞지 않습니다."}
        if not isinstance(d.get("voice", False), bool):
            return 400, {"ok": False, "error": "voice 는 true 나 false 여야 합니다."}
        if rid in self.rids:
            return 200, {"ok": True, "dup": True}
        if self.bot == "off":
            return 409, {"ok": False, "error": "폰adb 봇이 꺼져 있습니다."}
        self.rids.add(rid)
        self.requests.append(text)
        self.voices.append(d.get("voice", False))
        self.say(text, True, d.get("voice", False) and self.bot == "working")
        self.steps, self.stop_at, self.card, self.result, self.bot = [], None, None, None, "working"
        return 200, {"ok": True}

    def stop(self, _d):
        self.stops += 1
        self.stop_at, self.card = self.clock(), None
        return 200, {"ok": True}

    def key(self, d):
        dev, pub = d.get("device"), d.get("pub")
        if dev not in DEVICES or not isinstance(pub, str):
            return 400, {"ok": False, "error": "기기나 열쇠 형식이 맞지 않습니다."}
        try:
            der = base64.b64decode(pub, validate=True)
        except (ValueError, binascii.Error):
            der = b""
        if not is_p256(der):
            return 400, {"ok": False, "error": "열쇠 형식이 맞지 않습니다."}
        if self.keys.setdefault(dev, der) != der:
            return 409, {"ok": False, "error": "이미 다른 열쇠가 등록되어 있습니다."}
        return 200, {"ok": True, "name": hashlib.sha256(der).hexdigest()[:8]}

    def answer(self, d):
        allow, c = d.get("allow"), self.live()
        if not isinstance(allow, bool):
            return 400, {"ok": False, "error": "allow 는 true 나 false 여야 합니다."}
        if not c or c["id"] != d.get("id"):
            return 409, {"ok": False, "error": "이미 끝났거나 시간이 지난 확인입니다."}
        der = self.keys.get(c["device"])
        if allow and der and not verify(der, allow_text(c), d.get("sig")):
            return 403, {"ok": False, "error": "지문 서명이 맞지 않습니다."}
        self.card = None
        self.answers.append({"id": c["id"], "allow": allow, "signed": bool(allow and der)})
        return 200, {"ok": True}

    def fake_step(self, d):
        self.bot = "working"
        self.steps = [*self.steps, {"text": str(d["text"]), "at": int(self.clock())}][-5:]
        return 200, {"ok": True}

    def fake_confirm(self, d):
        if d.get("device") not in DEVICES or d.get("risk") not in RISKS or not d.get("what") or \
                any(ch in d["what"] for ch in "\r\n"):
            return 400, {"ok": False, "error": "확인 형식이 맞지 않습니다."}
        self.card = {"id": secrets.token_hex(8), "device": d["device"], "risk": d["risk"], "what": d["what"],
                     "app": "com.example.app", "at": self.clock()}
        return 200, {"ok": True, "id": self.card["id"]}

    def fake_result(self, d):
        self.bot = "ready"
        if d["text"] == "-":
            del self.talk[max(i for i, x in enumerate(self.talk) if x["mine"])]
            return 200, {"ok": True}
        self.say(str(d["text"]), False)
        self.result = {"id": secrets.token_hex(4), "text": str(d["text"]), "at": int(self.clock())}
        return 200, {"ok": True}

    def fake_set(self, d):
        self.bot, self.drop = d.get("bot", self.bot), d.get("drop_replies", self.drop)
        return 200, {"ok": True}

    def fake_log(self, _d):
        return 200, {"requests": self.requests, "voices": self.voices, "answers": self.answers, "stops": self.stops, "reads": self.reads,
                     "keys": {k: hashlib.sha256(v).hexdigest()[:8] for k, v in self.keys.items()}}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *_args):
        pass

    def reply(self, data):
        desk = self.server.desk
        gets = {"/api/phone/state": desk.state, "/api/phone/history": desk.history, "/fake/log": desk.fake_log}
        posts = {"/api/phone/request": desk.request, "/api/phone/stop": desk.stop, "/api/phone/key": desk.key,
                 "/api/phone/answer": desk.answer, "/fake/step": desk.fake_step, "/fake/confirm": desk.fake_confirm,
                 "/fake/result": desk.fake_result, "/fake/set": desk.fake_set}
        url = urlsplit(self.path)
        fn = (gets if data is None else posts).get(url.path)
        if data is None:
            data = dict(parse_qsl(url.query))
        with desk.lock:
            code, obj = fn(data) if fn else (404, {"ok": False, "error": "없음"})
            body = json.dumps(obj, ensure_ascii=False).encode()
            drop = desk.drop > 0 and self.path == "/api/phone/request"
            desk.drop -= drop
        if drop:                           # 처리는 했지만 답이 돌아가지 못한 상황
            self.close_connection = True
            return
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        self.reply(None)

    def do_POST(self):
        raw = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        try:
            data = json.loads(raw or b"{}")
            if not isinstance(data, dict):
                raise ValueError
        except ValueError:
            data = {}
        self.reply(data)


class Server(ThreadingHTTPServer):
    daemon_threads = True

    def __init__(self, port, clock):
        super().__init__(("127.0.0.1", port), Handler)
        self.desk = Desk(clock)
        self.host, self.port = self.server_address

    def stop(self):
        self.shutdown()
        self.server_close()


def start(port, clock=time.time):
    srv = Server(port, clock)
    threading.Thread(target=srv.serve_forever, kwargs={"poll_interval": 0.02}, daemon=True).start()
    return srv


if __name__ == "__main__":
    server = Server(int(sys.argv[1]) if len(sys.argv) > 1 else 18790, time.time)
    print(f"http://{server.host}:{server.port}", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
