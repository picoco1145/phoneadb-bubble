#!/usr/bin/env python3
"""말풍선 앱의 요청을 받아 Grok 으로 폰을 조작하는 예제 서버. 표준 라이브러리만 쓴다.

쓰는 법: XAI_API_KEY=... DEVICE=<adb devices 에 나오는 이름> python3 server/grok_server.py
골라 쓰는 환경 변수: PORT(18790), GROK_MODEL, MAX_STEPS(30), PUBLIC_HOST(앞에 둔 HTTPS 프록시의 이름)

127.0.0.1 에서만 듣는다. 로그인이 없으므로 밖으로 열 때는 접속을 막아 주는 프록시를 앞에 둔다.
대화와 지문 열쇠는 메모리에만 있고 끄면 사라진다.
"""
import hashlib
import json
import os
import secrets
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qsl, urlsplit

import grok
import phone
import sign
from agent import Stopped, Worker
from risk import RISKS

DEVICES = sorted(set(phone.MODELS.values()))
CONFIRM_SECS, STOP_SECS = 120, 300
PAGE, PAGE_ALL, PAGE_BYTES = 40, 200, 200_000        # 앱은 256KB 까지 읽는다
MAX_REQUEST, MAX_ANSWER, MAX_BODY = 4000, 4000, 64 * 1024
KEEP_TALK, KEEP_RIDS, KEEP_CONTEXT = 1000, 1000, 8


class Job:
    """사용자가 시킨 일 하나. 멈추면 되살아나지 않는다."""

    def __init__(self, before):
        self.before, self.inbox, self.asked, self.stopped = before, [], [], False
        self.voice = True                                # 받은 말이 모두 들은 말인지

    def check(self):
        if self.stopped:
            raise Stopped


class Desk:
    """앱과 주고받는 상태."""

    def __init__(self, hand, brain, clock=time.time, max_steps=30, log=lambda _text: None):
        self.phone, self.grok, self.clock, self.max_steps, self.log = hand, brain, clock, max_steps, log
        self.hand = threading.Lock()                     # 폰을 만지는 동안 잡는다
        self.cond = threading.Condition(threading.RLock())
        self.job, self.card, self.result, self.stop_at, self.steps = None, None, None, None, []
        self.keys, self.rids, self.talk = {}, {}, []
        self.cache_key = secrets.token_hex(16)

    # 일하는 쪽(agent.py)이 부르는 것

    def step(self, text):
        with self.cond:
            self.steps = [*self.steps, {"text": text, "at": int(self.clock())}][-5:]

    def take(self, job):
        """새로 들어온 말을 Grok 에게 줄 모양으로 꺼낸다."""
        with self.cond:
            new, job.inbox = job.inbox, []
        return [{"role": "user", "content": ("(voice) " if voice else "") + text} for text, voice in new]

    def end(self, job, text, force=False):
        """일을 끝낸다. 그 사이 새 말이 들어왔으면 끝내지 않고 거짓을 돌려준다."""
        with self.cond:
            job.check()
            if job.inbox and not force:
                return False
            if job.voice and text == "-":                # 폰에 한 말이 아니다. 대화에 남기지 않는다.
                self.talk = [t for t in self.talk if t["id"] not in job.asked]
            else:
                said = self.say(text[:MAX_ANSWER], False)
                self.result = {k: said[k] for k in ("id", "text", "at")}
            self.job = self.card = None
            if job.inbox:
                self.start(job.inbox)
            return True

    def approve(self, job, device, risk, what, app):
        """카드를 띄우고 기다린다. 서명된 허용을 받으면 빈 글, 아니면 까닭을 돌려준다."""
        with self.cond:
            job.check()
            c = self.card = {"id": secrets.token_hex(8), "device": device, "risk": risk, "what": what, "app": app, "at": self.clock(), "allow": None}
            while c["allow"] is None and self.live() is c:
                self.cond.wait(0.1)
            job.check()
            if c["allow"]:
                return ""
            return "refused" if c["allow"] is False else "said something new instead of approving" if job.inbox else "did not approve in time"

    # 앱이 부르는 것. (HTTP 번호, 답)을 돌려준다.

    def live(self):
        if self.card and self.clock() - self.card["at"] >= CONFIRM_SECS:
            self.card = None
        return self.card

    def state(self, _d):
        c, card = self.live(), None
        if c:
            card = {k: c[k] for k in ("id", "what", "risk", "app", "device")}
            card.update(risk_ko=RISKS[c["risk"]], left=int(CONFIRM_SECS - (self.clock() - c["at"])), finger=c["device"] in self.keys)
        stop = self.stop_at is not None and self.clock() - self.stop_at < STOP_SECS
        return 200, {"ok": True, "bot": "working" if self.job else "ready", "working": bool(self.job), "steps": self.steps, "stop": stop,
                     "confirm": card, "result": self.result}

    def history(self, d):
        end = len(self.talk)
        if d.get("before"):
            end = next((i for i, t in enumerate(self.talk) if t["id"] == d["before"]), None)
        if end is None:
            return 409, {"ok": False, "error": "이어서 볼 자리를 찾지 못했습니다. 지난 대화를 다시 열어 주세요."}
        start, said, size = end, 0, 0
        while start > 0 and end - start < PAGE_ALL:
            t = self.talk[start - 1]
            said += not t["heard"]
            size += len(json.dumps(t, ensure_ascii=False).encode()) + 2
            if said > PAGE or size > PAGE_BYTES:
                break
            start -= 1
        return 200, {"ok": True, "items": self.talk[start:end], "more": start > 0}

    def say(self, text, mine, heard=False):
        t = {"id": secrets.token_hex(8), "at": int(self.clock()), "mine": mine, "text": text, "heard": heard}
        self.talk = [*self.talk, t][-KEEP_TALK:]
        return t

    def request(self, d):
        text, rid, voice = d.get("text"), d.get("rid"), d.get("voice", False)
        if not isinstance(text, str) or not text.strip():
            return 400, {"ok": False, "error": "요청을 적어 주세요."}
        if len(text) > MAX_REQUEST:
            return 400, {"ok": False, "error": f"요청은 {MAX_REQUEST}자까지 적을 수 있습니다."}
        if not isinstance(rid, str) or not 0 < len(rid) <= 64:
            return 400, {"ok": False, "error": "rid 형식이 맞지 않습니다."}
        if not isinstance(voice, bool):
            return 400, {"ok": False, "error": "voice 는 true 나 false 여야 합니다."}
        if rid in self.rids:
            return 200, {"ok": True, "dup": True}
        self.rids[rid] = True
        if len(self.rids) > KEEP_RIDS:
            del self.rids[next(iter(self.rids))]
        text = text.encode("utf-8", "replace").decode()                # 짝이 없는 대리 문자는 보낼 수 없다
        self.steps, self.stop_at, self.card, self.result = [], None, None, None
        if self.job:
            self.join(self.job, text, voice, heard=voice)
        else:
            self.start([(text, voice)], new=True)
        self.cond.notify_all()
        return 200, {"ok": True}

    def join(self, job, text, voice, heard=False):
        job.inbox.append((text, voice))
        job.voice &= voice
        job.asked.append(self.say(text, True, heard)["id"])

    def start(self, messages, new=False):
        """일을 새로 시작한다. new 가 아니면 이미 대화에 적힌 말이다."""
        before = [{"role": "user" if t["mine"] else "assistant", "content": t["text"][:1000]} for t in self.talk[-KEEP_CONTEXT:]]
        self.job = job = Job(before if new else [])
        if new:
            for text, voice in messages:
                self.join(job, text, voice)
        else:
            job.inbox, job.voice = list(messages), False
        threading.Thread(target=self.work, args=(job,), daemon=True).start()

    def work(self, job):
        try:
            try:
                Worker(self, job, self.phone, self.grok, self.max_steps).run()
            except (grok.GrokError, phone.PhoneError) as e:
                self.end(job, str(e), force=True)
            except Stopped:
                raise
            except Exception as e:                       # 글에 화면 내용이 섞일 수 있으므로 종류만 적는다
                self.log(f"작업 중 오류: {type(e).__name__}")
                self.end(job, "서버 안에서 오류가 나서 멈췄습니다.", force=True)
        except Stopped:
            pass

    def stop(self, _d):
        self.stop_at = self.clock()
        if self.job:
            self.job.stopped = True
        self.job = self.card = None
        self.cond.notify_all()
        return 200, {"ok": True}

    def key(self, d):
        device, der = d.get("device"), sign.unpack(d.get("pub"))
        if device not in DEVICES or not sign.is_key(der):
            return 400, {"ok": False, "error": "기기나 열쇠 형식이 맞지 않습니다."}
        name = hashlib.sha256(der).hexdigest()[:8]
        if device not in self.keys:
            self.log(f"지문 열쇠를 등록했습니다: {device} {name}")
        if self.keys.setdefault(device, der) != der:
            return 409, {"ok": False, "error": "이미 다른 열쇠가 등록되어 있습니다. 서버를 다시 켜면 새로 등록할 수 있습니다."}
        return 200, {"ok": True, "name": name}

    def answer(self, d):
        allow, c = d.get("allow"), self.live()
        if not isinstance(allow, bool):
            return 400, {"ok": False, "error": "allow 는 true 나 false 여야 합니다."}
        if not c or c["id"] != d.get("id"):
            return 409, {"ok": False, "error": "이미 끝났거나 시간이 지난 확인입니다."}
        if allow:
            der = self.keys.get(c["device"])
            if not der or not sign.good(der, sign.text(c["device"], c["id"], c["risk"], c["what"]), d.get("sig")):
                return 403, {"ok": False, "error": "지문 서명이 맞지 않습니다."}
        c["allow"], self.card = allow, None
        self.cond.notify_all()
        return 200, {"ok": True}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    timeout = 20

    def log_message(self, *_args):
        pass

    def reply(self, code, obj):
        body = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        if code != 200:                                  # 읽지 않은 본문이 다음 요청으로 이어지지 않게 한다
            self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(body)

    def from_web(self):
        """브라우저에서 열린 다른 사이트가 부른 것인지. 앱은 이 머리말들을 보내지 않는다."""
        host = (self.headers.get("Host") or "").rsplit(":", 1)[0].lower()
        return host not in self.server.hosts or any(self.headers.get(h) for h in ("Origin", "Sec-Fetch-Site", "Referer"))

    def serve(self, table, read):
        url = urlsplit(self.path)
        if self.from_web():
            return self.reply(403, {"ok": False, "error": "앱에서만 쓸 수 있습니다."})
        fn = table.get(url.path.removeprefix("/api/phone/")) if url.path.startswith("/api/phone/") else None
        if not fn:
            return self.reply(404, {"ok": False, "error": "없는 주소입니다."})
        code, data = read(url)
        if code != 200:
            return self.reply(code, {"ok": False, "error": "요청 형식이 맞지 않습니다."})
        with self.server.desk.cond:
            code, obj = fn(data)
        self.reply(code, obj)

    def do_GET(self):
        desk = self.server.desk
        self.serve({"state": desk.state, "history": desk.history}, lambda url: (200, dict(parse_qsl(url.query))))

    def do_POST(self):
        desk = self.server.desk
        self.serve({"request": desk.request, "stop": desk.stop, "key": desk.key, "answer": desk.answer}, self.body)

    def body(self, _url):
        if self.headers.get_content_type() != "application/json":
            return 415, None
        size = self.headers.get("Content-Length", "")
        if not size.isascii() or not size.isdigit():
            return 400, None
        raw = self.rfile.read(min(int(size), 1 << 20))
        if int(size) > MAX_BODY:
            return 413, None
        try:
            data = json.loads(raw)
        except (ValueError, RecursionError):
            return 400, None
        return (200, data) if isinstance(data, dict) else (400, None)


class Server(ThreadingHTTPServer):
    daemon_threads = True

    def __init__(self, port, desk, public_host=""):
        super().__init__(("127.0.0.1", port), Handler)
        self.desk = desk
        self.host, self.port = self.server_address
        self.hosts = {"127.0.0.1", "localhost", public_host.lower()} - {""}

    def stop(self):
        with self.desk.cond:
            self.desk.stop({})
        self.shutdown()
        self.server_close()


def start(port, hand, brain, public_host="", **opts):
    srv = Server(port, Desk(hand, brain, **opts), public_host)
    threading.Thread(target=srv.serve_forever, kwargs={"poll_interval": 0.02}, daemon=True).start()
    return srv


def log(text):
    print(text, flush=True)


def main():
    key = os.environ.pop("XAI_API_KEY", "")              # adb 같은 자식 프로세스에 넘어가지 않게 뺀다
    if not key:
        sys.exit("XAI_API_KEY 가 없습니다. https://console.x.ai 에서 만든 열쇠를 환경 변수로 넣어 주세요.")
    if not os.environ.get("DEVICE"):
        sys.exit("DEVICE 가 없습니다. 'adb devices' 에 나오는 이름을 환경 변수로 넣어 주세요.")
    try:
        brain = grok.Grok(key, os.environ.get("GROK_MODEL") or grok.MODEL, log=log)
        hand = phone.Phone(os.environ["DEVICE"])
        port, steps = int(os.environ.get("PORT") or 18790), int(os.environ.get("MAX_STEPS") or 30)
        if not 0 <= port < 65536 or not 0 < steps <= 200:
            raise ValueError
    except ValueError:
        sys.exit("PORT 나 MAX_STEPS 가 맞지 않습니다.")
    except (grok.GrokError, phone.PhoneError) as e:
        sys.exit(str(e))
    try:
        name = hand.name()
        log(f"폰: {name}" if name else "이 기종은 지문으로 허용할 수 없어 위험한 조작은 모두 하지 않습니다.")
    except phone.PhoneError as e:
        log(f"폰에 아직 닿지 않습니다: {e}")
    try:
        srv = Server(port, Desk(hand, brain, max_steps=steps, log=log), os.environ.get("PUBLIC_HOST", ""))
    except OSError as e:
        sys.exit(f"127.0.0.1:{port} 을 열지 못했습니다: {e.strerror}")
    log(f"http://{srv.host}:{srv.port} ({brain.model}, 최대 {steps}단계). 끄려면 Ctrl+C 를 누르세요.")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
