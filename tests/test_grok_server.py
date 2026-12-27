"""Grok 서버 전체를 시험한다. xAI 와 adb 와 폰은 모두 가짜이고, 앱이 하는 일은 HTTP 로 흉내 낸다."""
import json
import os
import pathlib
import re
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request

HERE = pathlib.Path(__file__).parent
sys.path[:0] = [str(HERE), str(HERE.parent / "server")]
import fake_adb
import fake_server
import grok
import grok_server
import phone
import test_fake_server
from fake_grok import FakeGrok, call, say

KEY = "xai-made-up-key-for-tests"


def press(text, risk="none"):
    """마지막으로 받은 화면에서 그 글자의 번호를 찾아 누른다. 진짜 모델처럼 우리가 보낸 글만 본다."""
    return lambda body: call("tap", element=number(body, text), risk=risk)


def number(body, text):
    for item in reversed(body["input"]):
        if item.get("type") == "function_call_output" and "screen_data" in item["output"]:
            for line in json.loads(item["output"])["screen_data"]:
                m = re.match(r"\[(\d+)\]", line)
                if m and f'"{text}"' in line:
                    return int(m[1])
    raise AssertionError(f"화면에 없음: {text}")


class ServerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.key, cls.other = (test_fake_server.Key(cls.tmp.name, n) for n in "ab")

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def boot(self, *script, screen="chat", **opts):
        self.now, self.rid = 1000.0, 0
        self.adb, self.grok = fake_adb.FakeAdb(screen), FakeGrok(*script)
        self.addCleanup(self.grok.close)
        hand = phone.Phone(fake_adb.SERIAL, run=self.adb.run, pause=0)
        self.srv = grok_server.start(0, hand, grok.Grok(KEY, url=self.grok.url, pause=0), clock=lambda: self.now, **opts)
        self.addCleanup(self.srv.stop)

    def call(self, path, data=None, raw=None, **head):
        body = raw if data is None else json.dumps(data).encode()
        head = {"Content-Type": "application/json", **{k.replace("_", "-"): v for k, v in head.items()}}
        req = urllib.request.Request(f"http://127.0.0.1:{self.srv.port}/api/phone/{path}", body, head)
        try:
            with urllib.request.urlopen(req, timeout=5) as r:
                return r.status, json.load(r)
        except urllib.error.HTTPError as e:
            with e:
                return e.code, json.load(e)

    def ask(self, text="지어낸 부탁", **kw):
        self.rid += 1
        return self.call("request", {"text": text, "rid": f"r{self.rid}", "voice": False, **kw})

    def state(self):
        return self.call("state")[1]

    def until(self, test, why):
        end = time.monotonic() + 8
        while time.monotonic() < end:
            s = self.state()
            if test(s):
                return s
            time.sleep(0.01)
        self.fail(f"{why}: {s} 도구 답 {self.grok.outputs()}")

    def done(self):
        return self.until(lambda s: s["result"], "끝나지 않는다")["result"]["text"]

    def card(self):
        return self.until(lambda s: s["confirm"], "카드가 뜨지 않는다")["confirm"]

    def register(self, key=None):
        return self.call("key", {"device": "s23", "pub": (key or self.key).pub})

    def sig(self, c, key=None, **change):
        c = {**c, **change}
        return (key or self.key).sign("\n".join(("phoneadb-allow-v1", c["device"], c["id"], c["risk"], c["what"])))

    def allow(self, c, sig):
        return self.call("answer", {"id": c["id"], "allow": True, "sig": sig})[0]

    def taps(self):
        return [a for a in self.adb.did if a[1] == "tap"]

    # 흐름

    def test_whole_job(self):
        self.boot(call("read_screen"), press("대화"), lambda b: call("type_text", element=number(b, "메시지 입력"), text="안녕", risk="none"),
                  call("scroll", direction="down"), call("press_back"), call("press_home"), call("list_apps"),
                  call("open_app", package=fake_adb.SHOP, risk="none"), call("finish", text="다 했습니다."), screen="home")
        self.assertEqual(self.ask("친구에게 쓸 말을 적어 줘"), (200, {"ok": True}))
        self.assertEqual(self.done(), "다 했습니다.")
        s = self.state()
        self.assertEqual((s["bot"], s["working"], s["stop"], s["confirm"]), ("ready", False, False, None))
        self.assertTrue(0 < len(s["steps"]) <= 5)
        self.assertEqual(self.adb.typed, ["안녕"])
        self.assertEqual(self.adb.screen, "shop")
        self.assertIn(fake_adb.SHOP, self.grok.outputs()[6]["result"])
        items = self.call("history")[1]["items"]
        self.assertEqual([(i["mine"], i["text"]) for i in items], [(True, "친구에게 쓸 말을 적어 줘"), (False, "다 했습니다.")])
        self.assertEqual(set(items[0]), {"id", "at", "mine", "text", "heard"})

    def test_plain_answer_ends_the_job(self):
        self.boot(say("오늘은 지어낸 날입니다."))
        self.ask()
        self.assertEqual(self.done(), "오늘은 지어낸 날입니다.")
        self.assertEqual(self.adb.did, [])

    def test_what_is_sent_to_grok(self):
        self.boot(call("read_screen"), say("끝"), say("둘째 답"), screen="login")
        self.ask("첫 부탁")
        self.done()
        path, head = self.grok.heads[0]
        self.assertEqual((path, head["Authorization"], head["Content-Type"]), ("/v1/responses", f"Bearer {KEY}", "application/json"))
        first, second = self.grok.bodies
        self.assertFalse(first["store"])
        self.assertIn("reasoning.encrypted_content", first["include"])
        self.assertIn("data", first["instructions"])
        self.assertEqual(second["input"][:len(first["input"])], first["input"])
        self.assertIn("enc0", json.dumps(second["input"]))                       # 추론을 그대로 돌려준다
        self.assertNotIn("secret-in-field", json.dumps(self.grok.bodies))
        self.assertNotIn(KEY, json.dumps(self.grok.bodies))
        self.ask("이어서")
        self.done()
        talk = json.dumps(self.grok.bodies[-1]["input"], ensure_ascii=False)
        self.assertTrue("첫 부탁" in talk and "끝" in talk and "이어서" in talk)

    def test_request_while_working_joins_the_same_job(self):
        self.boot(call("read_screen"), say("둘 다 했습니다."))
        self.grok.hold.clear()
        self.ask("하나")
        self.until(lambda s: self.grok.bodies, "Grok 을 부르지 않는다")
        self.ask("둘", voice=True)
        self.grok.hold.set()
        self.assertEqual(self.done(), "둘 다 했습니다.")
        self.assertIn("둘", json.dumps(self.grok.bodies[-1]["input"][-1], ensure_ascii=False))
        self.assertEqual([i["heard"] for i in self.call("history")[1]["items"]], [False, True, False])

    def test_speech_not_meant_for_the_phone_leaves_nothing(self):
        self.boot(say("-"))
        self.ask("옆 사람과 나눈 지어낸 말", voice=True)
        self.until(lambda s: not s["working"] and self.grok.bodies, "끝나지 않는다")
        self.assertIsNone(self.state()["result"])
        self.assertEqual(self.call("history")[1]["items"], [])

    def test_same_shape_as_the_fake_server(self):
        """앱의 시험은 가짜 서버를 상대로 하므로, 두 서버의 답이 같은 모양이어야 한다."""
        self.sending()
        self.register()
        self.ask()
        self.card()
        fake = fake_server.start(0, clock=lambda: 1000.0)
        self.addCleanup(fake.stop)
        fake.desk.request({"text": "지어낸 부탁", "rid": "r"})
        fake.desk.fake_step({"text": "지어낸 일"})
        fake.desk.fake_confirm({"device": "s23", "risk": "send", "what": "지어낸 일"})

        def shape(v):
            return {k: shape(x) for k, x in v.items()} if isinstance(v, dict) else [shape(v[0])] if v and isinstance(v, list) else type(v)
        self.assertEqual(shape(self.state()), shape(fake.desk.state({})[1]))
        self.call("answer", {"id": self.card()["id"], "allow": False})
        self.done()
        fake.desk.fake_result({"text": "끝"})
        self.assertEqual(shape(self.state()["result"]), shape(fake.desk.state({})[1]["result"]))
        self.assertEqual(shape(self.call("history")[1]), shape(fake.desk.history({})[1]))

    # 확인과 서명

    def sending(self, **opts):
        self.boot(call("read_screen"), press("보내기"), call("finish", text="끝"), **opts)

    def test_signed_approval_does_that_one_step(self):
        self.sending()
        self.ask()
        c = self.card()
        self.assertEqual((c["risk"], c["risk_ko"], c["device"], c["app"], c["finger"], c["left"]), ("send", "보내기", "s23", fake_adb.CHAT, False, 120))
        self.assertIn("보내기", c["what"])
        self.assertEqual(self.taps(), [])
        self.assertEqual(self.register()[0], 200)
        c = self.card()
        self.assertTrue(c["finger"])
        self.grok.hold.clear()
        self.assertEqual(self.allow(c, self.sig(c)), 200)
        self.assertIsNone(self.state()["confirm"])
        self.assertEqual(self.allow(c, self.sig(c)), 409)                        # 한 번만 쓴다
        self.grok.hold.set()
        self.assertEqual(self.done(), "끝")
        self.assertEqual(len(self.taps()), 1)

    def test_approval_is_not_kept_for_the_next_step(self):
        self.boot(call("read_screen"), press("보내기"), press("보내기"), say("끝"))
        self.register()
        self.ask()
        c = self.card()
        self.allow(c, self.sig(c))
        again = self.until(lambda s: s["confirm"] and s["confirm"]["id"] != c["id"], "다시 묻지 않는다")["confirm"]
        self.assertEqual(self.allow(again, self.sig(c)), 403)
        self.assertEqual(len(self.taps()), 1)

    def test_bad_signatures_do_nothing(self):
        self.sending()
        self.ask()
        c = self.card()
        self.assertEqual(self.allow(c, self.sig(c)), 403)                        # 열쇠를 등록하지 않았다
        self.assertEqual(self.allow(c, None), 403)
        self.register()
        for why, sig in {"다른 열쇠": self.sig(c, self.other), "다른 id": self.sig(c, id="x"), "다른 일": self.sig(c, what="다른 일"),
                         "다른 위험": self.sig(c, risk="money"), "다른 기기": self.sig(c, device="s9"), "없음": None, "깨짐": "AAAA"}.items():
            with self.subTest(why):
                self.assertEqual(self.allow(c, sig), 403)
        self.assertEqual(self.taps(), [])
        self.assertEqual(self.card()["id"], c["id"])                             # 카드는 남아 있다
        self.assertEqual(self.call("answer", {"id": c["id"], "allow": "yes", "sig": self.sig(c)})[0], 400)
        self.assertEqual(self.call("answer", {"id": "x", "allow": True, "sig": self.sig(c)})[0], 409)

    def test_refusal(self):
        self.sending()
        self.ask()
        self.assertEqual(self.call("answer", {"id": self.card()["id"], "allow": False})[0], 200)
        self.assertEqual(self.done(), "끝")
        self.assertEqual(self.taps(), [])
        self.assertIn("refused", self.grok.outputs()[-1]["result"])

    def test_card_expires(self):
        self.sending()
        self.register()
        self.ask()
        c = self.card()
        self.now += 121
        self.assertEqual(self.allow(c, self.sig(c)), 409)
        self.assertEqual(self.done(), "끝")
        self.assertEqual(self.taps(), [])

    def test_screen_changed_after_approval(self):
        self.sending()
        self.register()
        self.ask()
        c = self.card()
        self.adb.screen = "sent"                                                 # 단추는 그대로인데 다른 글이 바뀌었다
        self.allow(c, self.sig(c))
        self.done()
        self.assertEqual(self.taps(), [])
        self.assertIn("changed", self.grok.outputs()[-1]["result"])

    def test_waits_for_the_apps_own_window_to_close(self):
        self.sending()
        self.register()
        self.ask()
        c = self.card()
        self.adb.screen, left = "bubble", [3]

        def close(adb):
            left[0] -= 1
            if left[0] == 0:
                adb.screen = "chat"
        self.adb.on_read = close
        self.allow(c, self.sig(c))
        self.done()
        self.assertEqual(len(self.taps()), 1)

    def test_other_phone_models_cannot_do_risky_steps(self):
        self.sending()
        self.adb.model = "Pixel 9"
        self.ask()
        self.assertEqual(self.done(), "끝")
        self.assertEqual(self.taps(), [])

    def test_opening_a_bank_asks_first(self):
        self.boot(call("open_app", package=fake_adb.BANK, risk="none"), say("끝"))
        self.ask()
        self.assertEqual(self.card()["risk"], "money")
        self.assertEqual(self.adb.did, [])

    def test_first_key_wins(self):
        self.boot()
        code, d = self.register()
        self.assertEqual((code, len(d["name"])), (200, 8))
        self.assertEqual(self.register()[0], 200)
        self.assertEqual(self.register(self.other)[0], 409)
        self.assertEqual(self.call("key", {"device": "s23", "pub": "AAAA"})[0], 400)
        self.assertEqual(self.call("key", {"device": "tv", "pub": self.key.pub})[0], 400)
        self.assertEqual(self.call("key", {"device": ["s23"], "pub": self.key.pub})[0], 400)

    # 막는 것

    def test_secret_fields_are_never_typed(self):
        self.boot(call("read_screen"), lambda b: call("type_text", element=number(b, "아이디") + 1, text="1234", risk="none"),
                  lambda b: call("type_text", element=number(b, "인증번호"), text="1234", risk="none"), say("끝"), screen="login")
        self.ask()
        self.done()
        self.assertEqual((self.adb.typed, self.adb.did), ([], []))
        self.assertIn("password", self.grok.outputs()[-1]["result"])

    def test_nothing_is_typed_when_a_secret_field_takes_the_focus(self):
        self.boot(call("read_screen"), lambda b: call("type_text", element=number(b, "찾기"), text="1234", risk="none"), say("끝"), screen="find")
        self.ask()
        self.done()
        self.assertEqual((self.adb.screen, self.adb.typed), ("code", []))

    def test_typing_can_need_approval_too(self):
        self.boot(call("read_screen"), lambda b: call("type_text", element=number(b, "메시지 입력"), text="지어낸 글", risk="send"), say("끝"))
        self.register()
        self.ask()
        c = self.card()
        self.assertIn("지어낸 글", c["what"])
        self.assertEqual((self.adb.typed, self.taps()), ([], []))
        self.allow(c, self.sig(c))
        self.done()
        self.assertEqual(self.adb.typed, ["지어낸 글"])

    def test_shell_injection(self):
        evil = '"; reboot; echo $(id) `id` \'x'
        self.boot(call("read_screen"), lambda b: call("type_text", element=number(b, "메시지 입력"), text=evil, risk="none"),
                  call("open_app", package="com.example.chat; reboot", risk="none"), call("tap", element="1; reboot", risk="none"),
                  call("scroll", direction="down; reboot"), call("shell", command="reboot"), say("끝"))
        self.ask()
        self.done()
        self.assertEqual(self.adb.typed, [evil])
        self.assertEqual(len(self.adb.did), 1)                                   # 글자 칸을 누른 것뿐이다
        self.assertFalse([c for c in self.adb.calls if "reboot" in " ".join(c)])

    def test_broken_tool_calls_are_answered(self):
        bad = {"type": "function_call", "name": "tap", "arguments": "{not json"}
        self.boot(call("read_screen"), bad, call("tap", element=0), call("tap", element=999, risk="none"), call("tap", element=-1, risk="none"),
                  call("tap", element=True, risk="none"), call("tap", element=1, risk="tiny"), [call("press_home"), call("press_back")], say("끝"))
        self.ask()
        self.assertEqual(self.done(), "끝")
        self.assertEqual(self.adb.did, [["input", "keyevent", "3"]])             # 한 번에 하나만 한다

    def test_step_limit(self):
        self.boot(*[call("press_back")] * 9, max_steps=4)
        self.ask()
        self.assertIn("4", self.done())
        self.assertEqual((len(self.adb.did), len(self.grok.bodies)), (4, 4))

    def test_lost_phone_is_told(self):
        self.boot(call("read_screen"), lambda b: say(json.loads(b["input"][-1]["output"])["result"]))
        self.adb.down = True
        self.ask()
        self.assertIn("adb", self.done())

    # 중단

    def test_stop_while_grok_thinks(self):
        self.boot(call("press_home"), say("새 일을 했습니다."))
        self.grok.hold.clear()
        self.ask()
        self.until(lambda s: self.grok.bodies, "Grok 을 부르지 않는다")
        self.assertEqual(self.call("stop", {}), (200, {"ok": True}))
        s = self.state()
        self.assertEqual((s["stop"], s["working"], s["bot"]), (True, False, "ready"))
        self.ask("새 일")
        self.assertFalse(self.state()["stop"])
        self.until(lambda s: len(self.grok.bodies) == 2, "새 일을 시작하지 않는다")
        self.grok.hold.set()
        self.assertEqual(self.done(), "새 일을 했습니다.")
        self.assertEqual(self.adb.did, [])                                       # 멈춘 일의 답은 버린다

    def test_stop_while_waiting_for_approval(self):
        self.sending()
        self.register()
        self.ask()
        c = self.card()
        self.call("stop", {})
        self.assertIsNone(self.state()["confirm"])
        self.assertEqual(self.allow(c, self.sig(c)), 409)
        time.sleep(0.2)
        self.assertEqual((self.taps(), self.state()["result"]), ([], None))
        self.assertEqual(len(self.grok.bodies), 2)

    def test_stop_between_reading_and_pressing(self):
        self.boot(call("read_screen"), press("그림"), say("끝"))
        reads = []

        def stop(_adb):
            reads.append(1)
            if len(reads) == 2:
                self.call("stop", {})
        self.adb.on_read = stop
        self.ask()
        self.until(lambda s: s["stop"], "멈추지 않는다")
        time.sleep(0.2)
        self.assertEqual(self.adb.did, [])

    def test_stop_mark_fades(self):
        self.boot()
        self.call("stop", {})
        self.assertTrue(self.state()["stop"])
        self.now += 301
        self.assertFalse(self.state()["stop"])

    # 요청과 연결

    def test_same_rid_runs_once(self):
        self.boot(say("끝"), say("두 번"))
        self.assertEqual(self.ask(rid="same"), (200, {"ok": True}))
        self.done()
        self.assertEqual(self.ask(rid="same"), (200, {"ok": True, "dup": True}))
        self.assertEqual(self.state()["result"]["text"], "끝")
        self.assertEqual(len(self.grok.bodies), 1)

    def test_same_rid_at_the_same_time(self):
        self.boot(say("끝"))
        got = []
        ts = [threading.Thread(target=lambda: got.append(self.ask(rid="same")[1])) for _ in range(8)]
        [t.start() for t in ts]
        [t.join() for t in ts]
        self.done()
        self.assertEqual(sum("dup" in g for g in got), 7)
        self.assertEqual(len(self.grok.bodies), 1)

    def test_bad_requests(self):
        self.boot()
        for bad in ({"text": " "}, {"text": 3}, {"rid": ""}, {"rid": "x" * 65}, {"rid": None}, {"voice": "yes"}, {"text": "가" * 5000}):
            with self.subTest(str(bad)[:20]):
                self.assertEqual(self.ask(**bad)[0], 400)
        self.assertEqual(self.call("request", raw=b"[]")[0], 400)
        self.assertEqual(self.call("request", raw=b"{")[0], 400)
        self.assertEqual(self.call("nothing")[0], 404)
        self.assertEqual(self.call("request", raw=b"x" * 70000)[0], 413)
        self.assertEqual(self.grok.bodies, [])

    def test_web_pages_cannot_reach_it(self):
        self.boot()
        body = {"text": "지어낸 부탁", "rid": "web"}
        self.assertEqual(self.call("request", body, Origin="https://evil.example")[0], 403)
        self.assertEqual(self.call("request", body, Content_Type="text/plain")[0], 415)
        self.assertEqual(self.call("state", Host="evil.example")[0], 403)
        self.assertEqual(self.call("history", Sec_Fetch_Site="cross-site")[0], 403)
        self.assertEqual(self.grok.bodies, [])

    def test_own_https_name_can_be_allowed(self):
        self.boot(public_host="phone.example")
        self.assertEqual(self.call("state", Host="phone.example")[0], 200)

    def test_listens_on_loopback_only(self):
        self.boot()
        self.assertEqual(self.srv.host, "127.0.0.1")

    def test_history_pages(self):
        self.boot()
        for i in range(45):
            self.srv.desk.say(f"지어낸 말 {i}", i % 2 == 0)
        page = self.call("history")[1]
        self.assertEqual((len(page["items"]), page["more"], page["items"][-1]["text"]), (40, True, "지어낸 말 44"))
        rest = self.call("history?before=" + page["items"][0]["id"])[1]
        self.assertEqual((len(rest["items"]), rest["more"]), (5, False))
        self.assertEqual(self.call("history?before=none")[0], 409)
        for i in range(60):
            self.srv.desk.say("가" * 4000, False)
        self.assertLess(len(json.dumps(self.call("history")[1], ensure_ascii=False).encode()), 256 * 1024)

    # xAI 오류와 열쇠

    def test_request_that_arrives_while_a_job_fails_is_still_done(self):
        self.boot(401, say("두 번째 답"))
        self.grok.hold.clear()
        self.ask("첫 부탁")
        self.until(lambda _s: self.grok.bodies, "Grok 을 부르지 않는다")
        self.ask("둘째 부탁")
        self.grok.hold.set()
        self.until(lambda s: not s["working"] and s["result"] and s["result"]["text"] == "두 번째 답", "둘째 부탁을 하지 않는다")
        self.assertEqual(self.grok.bodies[1]["input"], [{"role": "user", "content": "둘째 부탁"}])
        said = [t["text"] for t in self.call("history")[1]["items"]]
        self.assertEqual((said[:2], said[3], len(said)), (["첫 부탁", "둘째 부탁"], "두 번째 답", 4))

    def test_grok_errors_do_not_show_the_key(self):
        for script, want in (((401,), "XAI_API_KEY"), ((400,), "400"), ((302, 302), "302"), ((429, 429), "429"), ((503, 503), "503"),
                             ((b"not json",), "Grok"), ((b"[]",), "Grok"), (([],), "Grok")):
            with self.subTest(want):
                self.boot(*script)
                self.ask()
                text = self.done()
                self.assertIn(want, text)
                self.assertNotIn(KEY, text)
                self.assertFalse([p for p, _h in self.grok.heads if p == "GET"])     # 다른 곳으로 열쇠를 들고 가지 않는다

    def test_busy_grok_is_tried_once_more(self):
        self.boot(503, say("끝"))
        self.ask()
        self.assertEqual(self.done(), "끝")


class MainTest(unittest.TestCase):
    """python3 server/grok_server.py 를 그대로 띄운다. PATH 의 adb 는 가짜이다."""

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = pathlib.Path(tmp.name)
        adb = self.dir / "adb"
        adb.write_text(f'#!/bin/sh\nexec "{sys.executable}" -B "{HERE / "fake_adb.py"}" "$@"\n')
        adb.chmod(0o700)
        self.env = {"PATH": f"{self.dir}:/usr/bin:/bin", "FAKE_ADB_DIR": tmp.name, "DEVICE": fake_adb.SERIAL, "XAI_API_KEY": KEY, "PORT": "0"}

    def run_with(self, **env):
        env = {k: v for k, v in {**self.env, **env}.items() if v is not None}
        return subprocess.run([sys.executable, "-B", str(HERE.parent / "server" / "grok_server.py")], env=env, capture_output=True, text=True, timeout=10)

    def test_needs_key_and_device(self):
        for name in ("XAI_API_KEY", "DEVICE"):
            done = self.run_with(**{name: None})
            self.assertNotEqual(done.returncode, 0)
            self.assertIn(name, done.stderr)
            self.assertNotIn(KEY, done.stdout + done.stderr)
        self.assertNotEqual(self.run_with(DEVICE="-a; reboot").returncode, 0)
        self.assertNotEqual(self.run_with(XAI_API_KEY="two\nlines").returncode, 0)

    def test_real_process(self):
        """가짜 adb 는 XAI_API_KEY 가 보이면 실패한다. xAI 는 부르지 않는다."""
        log = open(self.dir / "log", "w+")
        self.addCleanup(log.close)
        p = subprocess.Popen([sys.executable, "-B", "-u", str(HERE.parent / "server" / "grok_server.py")], env=self.env, stdout=log, stderr=log)
        self.addCleanup(p.wait)
        self.addCleanup(p.terminate)
        end = time.monotonic() + 8
        while time.monotonic() < end and not (m := re.search(r"http://127\.0\.0\.1:(\d+)", (self.dir / "log").read_text())):
            time.sleep(0.02)
        with urllib.request.urlopen(f"http://127.0.0.1:{m[1]}/api/phone/state", timeout=5) as r:
            self.assertTrue(json.load(r)["ok"])
        text = (self.dir / "log").read_text()
        self.assertIn("s23", text)
        self.assertNotIn(KEY, text)


if __name__ == "__main__":
    os.environ.pop("XAI_API_KEY", None)
    unittest.main()
