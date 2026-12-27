"""가짜 서버가 설계의 JSON 형식을 지키는지 확인한다. 서명은 /usr/bin/openssl 로 만들고 검증한다."""
import base64
import hashlib
import json
import pathlib
import subprocess
import sys
import tempfile
import unittest
import urllib.error
import urllib.request

sys.path.insert(0, str(pathlib.Path(__file__).parent))
import fake_server

OPENSSL = "/usr/bin/openssl"


class Key:
    """시험에만 쓰는 임시 열쇠."""

    def __init__(self, folder, name):
        self.pem = f"{folder}/{name}.pem"
        subprocess.run([OPENSSL, "ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", self.pem],
                       check=True, capture_output=True)
        self.der = subprocess.run([OPENSSL, "pkey", "-in", self.pem, "-pubout", "-outform", "DER"],
                                  check=True, capture_output=True).stdout
        self.pub = base64.b64encode(self.der).decode()

    def sign(self, text):
        out = subprocess.run([OPENSSL, "dgst", "-sha256", "-sign", self.pem], input=text.encode(),
                             check=True, capture_output=True).stdout
        return base64.b64encode(out).decode()


class FakeServerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.key, cls.other = Key(cls.tmp.name, "a"), Key(cls.tmp.name, "b")

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def setUp(self):
        self.now = 1000.0
        self.srv = fake_server.start(0, clock=lambda: self.now)
        self.addCleanup(self.srv.stop)

    def call(self, path, data=None):
        body = None if data is None else json.dumps(data).encode()
        req = urllib.request.Request(f"http://127.0.0.1:{self.srv.port}{path}", body, {"Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=5) as r:
                return r.status, json.load(r)
        except urllib.error.HTTPError as e:
            with e:
                return e.code, json.load(e)

    def state(self):
        return self.call("/api/phone/state")[1]

    def confirm(self, **kw):
        return self.call("/fake/confirm", {"device": "s9", "risk": "send", "what": '"보내기" 누르기', **kw})[1]["id"]

    def text(self, cid, what='"보내기" 누르기'):
        return f"phoneadb-allow-v1\ns9\n{cid}\nsend\n{what}"

    def test_listens_on_loopback_only(self):
        self.assertEqual(self.srv.host, "127.0.0.1")

    def test_first_state_is_empty(self):
        self.assertEqual(self.state(), {"ok": True, "bot": "ready", "working": False, "steps": [], "stop": False,
                                        "confirm": None, "result": None})

    def test_same_rid_is_delivered_once(self):
        self.assertEqual(self.call("/api/phone/request", {"text": "계산기 열어", "rid": "r1"}), (200, {"ok": True}))
        self.assertEqual(self.call("/api/phone/request", {"text": "계산기 열어", "rid": "r1"}),
                         (200, {"ok": True, "dup": True}))
        self.assertEqual(self.call("/fake/log")[1]["requests"], ["계산기 열어"])

    def test_bad_requests_are_refused(self):
        self.assertEqual(self.call("/api/phone/request", {"text": " ", "rid": "r1"})[0], 400)
        self.assertEqual(self.call("/api/phone/request", {"text": "가", "rid": "x" * 65})[0], 400)

    def test_voice_mark_is_recorded_and_must_be_a_boolean(self):
        self.call("/api/phone/request", {"text": "말", "rid": "r1", "voice": True})
        self.call("/api/phone/request", {"text": "글", "rid": "r2"})
        self.assertEqual(self.call("/api/phone/request", {"text": "가", "rid": "r3", "voice": "true"})[0], 400)
        self.assertEqual(self.call("/fake/log")[1]["voices"], [True, False])

    def test_refused_request_can_be_sent_again_with_same_rid(self):
        self.call("/fake/set", {"bot": "off"})
        self.assertEqual(self.call("/api/phone/request", {"text": "가", "rid": "r1"})[0], 409)
        self.call("/fake/set", {"bot": "ready"})
        self.assertEqual(self.call("/api/phone/request", {"text": "가", "rid": "r1"}), (200, {"ok": True}))

    def test_key_first_registration_wins(self):
        name = hashlib.sha256(self.key.der).hexdigest()[:8]
        self.assertEqual(self.call("/api/phone/key", {"device": "s9", "pub": self.key.pub}), (200, {"ok": True, "name": name}))
        self.assertEqual(self.call("/api/phone/key", {"device": "s9", "pub": self.key.pub}), (200, {"ok": True, "name": name}))
        self.assertEqual(self.call("/api/phone/key", {"device": "s9", "pub": self.other.pub})[0], 409)
        self.assertEqual(self.call("/api/phone/key", {"device": "s10", "pub": self.key.pub})[0], 400)
        self.assertEqual(self.call("/api/phone/key", {"device": "s23", "pub": "bm9wZQ=="})[0], 400)

    def test_confirm_says_whether_key_is_registered(self):
        self.confirm()
        self.assertIs(self.state()["confirm"]["finger"], False)
        self.call("/api/phone/key", {"device": "s9", "pub": self.key.pub})
        self.assertIs(self.state()["confirm"]["finger"], True)

    def test_allow_needs_right_signature_once_registered(self):
        self.call("/api/phone/key", {"device": "s9", "pub": self.key.pub})
        cid = self.confirm()
        good = self.key.sign(self.text(cid))
        bad = {"없음": None, "빈 글": "", "글자 아님": 7, "다른 열쇠": self.other.sign(self.text(cid)),
               "다른 내용": self.key.sign(self.text(cid, "계산기 열기")), "끝 줄바꿈": self.key.sign(self.text(cid) + "\n"),
               "base64 아님": "!!!"}
        for why, sig in bad.items():
            with self.subTest(why):
                self.assertEqual(self.call("/api/phone/answer", {"id": cid, "allow": True, "sig": sig})[0], 403)
        self.assertEqual(self.call("/fake/log")[1]["answers"], [])
        self.assertEqual(self.call("/api/phone/answer", {"id": cid, "allow": True, "sig": good}), (200, {"ok": True}))
        self.assertEqual(self.call("/fake/log")[1]["answers"], [{"id": cid, "allow": True, "signed": True}])
        self.assertEqual(self.call("/api/phone/answer", {"id": cid, "allow": True, "sig": good})[0], 409)

    def test_deny_needs_no_signature(self):
        self.call("/api/phone/key", {"device": "s9", "pub": self.key.pub})
        cid = self.confirm()
        self.assertEqual(self.call("/api/phone/answer", {"id": cid, "allow": False})[0], 200)
        self.assertIsNone(self.state()["confirm"])

    def test_newline_in_confirm_is_refused(self):
        self.assertEqual(self.call("/fake/confirm", {"device": "s9", "risk": "send", "what": "가\n나"})[0], 400)

    def test_confirm_expires_after_two_minutes(self):
        cid = self.confirm()
        self.now += 119
        self.assertEqual(self.state()["confirm"]["left"], 1)
        self.now += 1
        self.assertIsNone(self.state()["confirm"])
        self.assertEqual(self.call("/api/phone/answer", {"id": cid, "allow": False})[0], 409)

    def test_stop_ends_confirm_and_next_request_clears_it(self):
        self.confirm()
        self.call("/api/phone/stop", {})
        self.assertTrue(self.state()["stop"])
        self.assertIsNone(self.state()["confirm"])
        self.call("/api/phone/request", {"text": "다시", "rid": "r2"})
        self.assertFalse(self.state()["stop"])

    def test_steps_keep_last_five(self):
        for i in range(7):
            self.call("/fake/step", {"text": f"{i}단계"})
        self.assertEqual([s["text"] for s in self.state()["steps"]], [f"{i}단계" for i in range(2, 7)])

    def test_lost_reply_still_counts_as_delivered(self):
        self.call("/fake/set", {"drop_replies": 1})
        with self.assertRaises(OSError):
            self.call("/api/phone/request", {"text": "한 번만", "rid": "r9"})
        self.assertEqual(self.call("/api/phone/request", {"text": "한 번만", "rid": "r9"}), (200, {"ok": True, "dup": True}))
        self.assertEqual(self.call("/fake/log")[1]["requests"], ["한 번만"])

    def test_history_comes_in_pages(self):
        new = self.call("/api/phone/history")[1]
        self.assertEqual((len(new["items"]), new["more"], new["items"][-1]["id"]), (46, True, "t49"))
        self.assertLessEqual(sum(not i["heard"] for i in new["items"]), 40)
        old = self.call("/api/phone/history?before=" + new["items"][0]["id"])[1]
        self.assertEqual(([i["id"] for i in old["items"]], old["more"]), ([f"t{i}" for i in range(13)] + ["h0", "h1"], False))
        self.assertEqual(self.call("/api/phone/history?before=nope")[0], 409)

    def test_history_marks_words_heard_while_working(self):
        new = self.call("/api/phone/history")[1]["items"]
        old = self.call("/api/phone/history?before=" + new[0]["id"])[1]["items"]
        runs = "".join("h" if i["heard"] else " " for i in old + new).split()
        self.assertEqual([len(r) for r in runs], [4, 2, 5])
        self.assertTrue(old[-1]["heard"] and new[0]["heard"])           # 넷은 쪽 경계에 걸쳐 있다
        self.assertTrue(all(i["mine"] for i in old + new if i["heard"]))
        self.assertEqual([i["at"] for i in old + new], sorted(i["at"] for i in old + new))

    def test_history_follows_requests_and_answers(self):
        def last(n):
            return [(i["text"], i["mine"], i["heard"]) for i in self.call("/api/phone/history")[1]["items"][-n:]]
        self.call("/api/phone/request", {"text": "첫 요청", "rid": "a", "voice": True})
        self.call("/api/phone/request", {"text": "일하는 중에 들린 말", "rid": "b", "voice": True})
        self.call("/api/phone/request", {"text": "일하는 중에 적은 말", "rid": "c"})
        self.assertEqual(last(3), [("첫 요청", True, False), ("일하는 중에 들린 말", True, True), ("일하는 중에 적은 말", True, False)])
        self.call("/fake/result", {"text": "답"})
        self.assertEqual(last(1), [("답", False, False)])
        self.call("/api/phone/request", {"text": "답할 것이 없는 말", "rid": "d"})
        self.call("/fake/result", {"text": "-"})                        # 봇이 "-"로 답한 말은 빠진다
        self.assertEqual(last(1), [("답", False, False)])


if __name__ == "__main__":
    unittest.main()
