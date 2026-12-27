"""화면 읽기, 위험 낱말, adb 명령, 서명 검사를 하나씩 확인한다. 폰과 xAI 는 쓰지 않는다."""
import pathlib
import sys
import tempfile
import unittest

HERE = pathlib.Path(__file__).parent
sys.path[:0] = [str(HERE), str(HERE.parent / "server")]
import fake_adb
import phone
import risk
import sign
import test_fake_server


def screen(name):
    return phone.Screen(fake_adb.xml(name))


def pick(s, text, nth=0):
    return [n for n in s.nodes if n.text == text][nth]


class ScreenTest(unittest.TestCase):
    def test_lists_what_can_be_read_or_pressed(self):
        s = screen("chat")
        self.assertEqual((s.app, s.size), (fake_adb.CHAT, (1000, 2000)))
        text = "\n".join(s.lines())
        self.assertIn('Button "보내기"', text)
        self.assertIn("message_box", text)
        self.assertIn('"모두 삭제"', text)

    def test_password_text_never_leaves_the_server(self):
        text = "\n".join(screen("login").lines())
        self.assertNotIn("secret-in-field", text)
        self.assertIn("password", text)

    def test_text_cannot_forge_a_line_or_hide_letters(self):
        s = screen("tricky")
        self.assertEqual(len([x for x in s.lines() if x.startswith("[")]), 2)
        self.assertFalse(any(ch in "\n\r\u200b\u2060" for x in s.lines() for ch in x))

    def test_bubble_app_is_left_out(self):
        self.assertEqual(screen("bubble").lines(), [])

    def test_long_screens_are_cut(self):
        fake_adb.SCREENS["long"] = (fake_adb.CHAT, [fake_adb.node(f"지어낸 줄 {i} " + "가" * 500, i) for i in range(400)])
        self.addCleanup(fake_adb.SCREENS.pop, "long")
        lines = screen("long").lines()
        self.assertLess(sum(map(len, lines)), 13_000)
        self.assertIn("scroll", lines[-1])

    def test_finds_the_same_element_only(self):
        s = screen("same")
        second = pick(s, "Delete", 1)
        self.assertEqual(screen("same").find(second).bounds, second.bounds)
        self.assertIsNone(screen("chat").find(second))
        self.assertIsNone(s.find(second._replace(bounds=(0, 700, 1000, 800))))      # 같은 이름이 둘이면 짐작하지 않는다
        send = pick(screen("chat"), "보내기")
        self.assertEqual(screen("chat").find(send._replace(bounds=(0, 700, 1000, 800))).bounds, send.bounds)

    def test_broken_or_hostile_xml_is_an_error(self):
        for bad in ("", "<hierarchy>", '<!DOCTYPE a [<!ENTITY b "c">]><hierarchy/>', "<hierarchy rotation='0'></hierarchy>"):
            with self.subTest(bad), self.assertRaises(phone.PhoneError):
                phone.Screen(bad)


class RiskTest(unittest.TestCase):
    def tap(self, name, text, claimed="none", nth=0):
        s = screen(name)
        return risk.tap(s, pick(s, text, nth), claimed)

    def nameless(self, s, top):
        return next(n for n in s.nodes if n.clickable and not n.text and n.bounds[1] == top)

    def test_server_sees_risky_words_even_if_grok_says_none(self):
        for name, text, want in (("chat", "보내기", "send"), ("shop", "Buy now", "money"), ("same", "Delete", "delete"),
                                 ("tricky", "보 내 기", "send")):
            with self.subTest(text):
                self.assertEqual(self.tap(name, text)[0], want)

    def test_words_inside_or_on_top_count(self):
        s = screen("chat")
        self.assertEqual(risk.tap(s, self.nameless(s, 500), "none")[0], "delete")
        self.assertIn("모두 삭제", risk.tap(s, self.nameless(s, 500), "none")[1])
        self.assertEqual(self.tap("over", "그림")[0], "money")         # 다른 단추가 덮고 있다

    def test_plain_yes_takes_its_meaning_from_the_screen(self):
        got = self.tap("ask", "확인")
        self.assertEqual(got[0], "delete")
        self.assertIn("사진 3장을 삭제할까요?", got[1])
        self.assertIsNone(self.tap("plain", "확인")[0])

    def test_nameless_button_needs_approval_but_harmless_ones_do_not(self):
        s = screen("chat")
        self.assertEqual(risk.tap(s, self.nameless(s, 400), "none")[0], "security")
        self.assertIsNone(self.tap("chat", "그림")[0])
        self.assertIsNone(self.tap("chat", "메시지 입력")[0])

    def test_grok_can_raise_the_risk_but_not_lower_it(self):
        self.assertEqual(self.tap("chat", "그림", "money")[0], "money")
        self.assertEqual(self.tap("chat", "보내기", "none")[0], "send")

    def test_same_names_are_told_apart(self):
        self.assertNotEqual(self.tap("same", "Delete", nth=0)[1], self.tap("same", "Delete", nth=1)[1])

    def test_words_on_the_card_can_be_signed(self):
        what = self.tap("tricky", "보 내 기")[1]
        self.assertFalse(any(c in what for c in "\n\u200b\u2060"))
        self.assertLessEqual(len(risk.quote("가" * 500)), 90)

    def test_words(self):
        for text, want in (("결 제 하기", "money"), ("Place order", "money"), ("Sign in", "security"), ("앱 설치", "security"),
                           ("btnSendMessage", "send"), ("btn_send", "send"), ("Uninstall", "delete"), ("Factory reset", "delete"),
                           ("전화 걸기", "send"), ("ＤＥＬＥＴＥ", "delete"), ("날씨", None), ("Display", None), ("recall", None)):
            with self.subTest(text):
                self.assertEqual(risk.word(text), want)

    def test_opening_a_bank_needs_approval(self):
        self.assertEqual(risk.app(fake_adb.BANK, "none")[0], "money")
        self.assertIsNone(risk.app(fake_adb.CHAT, "none")[0])

    def test_secret_fields(self):
        self.assertEqual([risk.secret(n) for n in screen("login").nodes[1:]], [False, True, True])


class PhoneTest(unittest.TestCase):
    def setUp(self):
        self.adb = fake_adb.FakeAdb()
        self.phone = phone.Phone(fake_adb.SERIAL, run=self.adb.run, pause=0)

    def test_model_becomes_the_name_the_app_uses(self):
        for model, want in (("SM-S911N", "s23"), ("SM-S918B", "s23"), ("SM-G960N", "s9"), ("Pixel 9", "")):
            self.adb.model = model
            self.assertEqual(self.phone.name(), want)

    def test_reads_through_a_file_when_the_terminal_gives_nothing(self):
        self.adb.tty = False
        self.assertEqual(self.phone.read().app, fake_adb.CHAT)

    def test_moves_the_bubble_away_before_a_tap(self):
        self.phone.tap((10, 210))
        self.assertIn("AVOID", self.adb.calls[-2][4])
        self.assertEqual(self.adb.did, [["input", "tap", "10", "210"]])

    def test_does_not_tap_when_the_bubble_is_in_the_way(self):
        self.adb.avoid = (2, "refused=input-open")
        with self.assertRaises(phone.PhoneError):
            self.phone.tap((10, 210))
        self.assertEqual(self.adb.did, [])

    def test_text_reaches_the_phone_untouched(self):
        for text in ("한글 글", '"; reboot; "', "$(reboot)", "`id` | sh && reboot #", "it's\\ok 😀"):
            self.phone.type(text)
            self.assertEqual(self.adb.typed[-1], text)
        self.assertEqual(self.adb.did, [])

    def test_text_that_the_app_would_refuse_is_not_sent(self):
        for text in ("", "두 줄\n글", "가" * 2001, "\x1b[A", "\ud800"):
            with self.subTest(ascii(text[:5])), self.assertRaises(phone.PhoneError):
                self.phone.type(text)
        self.assertEqual(self.adb.calls, [])

    def test_only_installed_apps_with_plain_names_open(self):
        self.phone.open(fake_adb.SHOP)
        self.assertEqual(self.adb.screen, "shop")
        done = len(self.adb.did)
        for name in ("com.a;reboot", "com.example.chat; reboot", "com.example.chat/.Other", "$(id).a", "-n", "", "com.none.here",
                     fake_adb.BUBBLE, "a.b\nreboot", "com.example.chat\n"):
            with self.subTest(name), self.assertRaises(phone.PhoneError):
                self.phone.open(name)
        self.assertEqual(len(self.adb.did), done)

    def test_every_word_is_quoted_for_the_phones_shell(self):
        self.phone._shell("input", "tap", "1; reboot", "2")
        self.assertEqual(self.adb.calls[-1], ["adb", "-s", fake_adb.SERIAL, "shell", "input tap '1; reboot' 2"])
        self.assertEqual(self.adb.did, [["input", "tap", "1; reboot", "2"]])       # 한 낱말로 남는다

    def test_lost_phone_is_an_error(self):
        self.adb.down = True
        with self.assertRaises(phone.PhoneError):
            self.phone.read()


class SignTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.key, cls.other = (test_fake_server.Key(cls.tmp.name, n) for n in "ab")

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def test_text_is_the_one_the_app_signs(self):
        """tests/java 의 시험이 앱 쪽에서 같은 모양을 확인한다."""
        self.assertEqual(sign.text("s23", "a1", "send", '"보내기" 누르기'), 'phoneadb-allow-v1\ns23\na1\nsend\n"보내기" 누르기')

    def test_only_the_right_key_and_text_pass(self):
        t = sign.text("s23", "a1", "send", "글")
        self.assertTrue(sign.good(self.key.der, t, self.key.sign(t)))
        for why, s in {"다른 열쇠": self.other.sign(t), "다른 글": self.key.sign(t + "x"), "없음": None, "숫자": 7, "빈 글": "",
                       "깨짐": "!!", "한글": "가", "잘림": self.key.sign(t)[:40]}.items():
            with self.subTest(why):
                self.assertFalse(sign.good(self.key.der, t, s))

    def test_only_p256_keys_are_taken(self):
        self.assertTrue(sign.is_key(self.key.der))
        off_curve = self.key.der[:-1] + bytes([self.key.der[-1] ^ 1])
        for bad in (b"", b"nope", self.key.der + b"0", self.key.der[:-1], off_curve):
            self.assertFalse(sign.is_key(bad))


if __name__ == "__main__":
    unittest.main()
