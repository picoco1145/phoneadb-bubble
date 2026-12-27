"""앱 선언이 설계의 권한과 공개 범위를 지키는지 확인한다."""
import pathlib
import re
import unittest
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).parent.parent
A = "{http://schemas.android.com/apk/res/android}"
WANT = {"SYSTEM_ALERT_WINDOW", "RECORD_AUDIO", "POST_NOTIFICATIONS", "INTERNET", "FOREGROUND_SERVICE",
        "FOREGROUND_SERVICE_SPECIAL_USE", "FOREGROUND_SERVICE_MICROPHONE", "MODIFY_AUDIO_SETTINGS", "USE_BIOMETRIC",
        "RECEIVE_BOOT_COMPLETED", "WAKE_LOCK"}


class ManifestTest(unittest.TestCase):
    def setUp(self):
        self.root = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
        self.app = self.root.find("application")

    def test_permissions_are_exactly_the_agreed_ones(self):
        got = {p.get(A + "name").removeprefix("android.permission.") for p in self.root.iter("uses-permission")}
        self.assertEqual(got, WANT)

    def test_only_expected_parts_are_open_to_other_apps(self):
        opened = {c.get(A + "name"): c.get(A + "permission") for c in self.app if c.get(A + "exported") == "true"}
        self.assertEqual(opened, {".MainActivity": None, ".CommandReceiver": "android.permission.DUMP",
                                  ".HangulIme": "android.permission.BIND_INPUT_METHOD"})
        for c in self.app:
            if c.tag in ("activity", "service", "receiver", "provider"):
                self.assertIn(c.get(A + "exported"), ("true", "false"), c.get(A + "name"))

    def test_first_screen_keeps_its_name_and_shows_over_settings(self):
        """홈 화면 아이콘이 MainActivity 를 가리킨다. 설정 화면이 위에 떠 있어도 다시 열면 대화가 보여야 한다."""
        screens = {a.get(A + "name"): a for a in self.app.iter("activity")}
        self.assertEqual([n for n, a in screens.items() if a.find("intent-filter/category") is not None], [".MainActivity"])
        self.assertEqual(screens[".MainActivity"].get(A + "launchMode"), "singleTask")
        self.assertNotIn(".HistoryActivity", screens)
        self.assertEqual(screens[".SettingsActivity"].get(A + "exported"), "false")

    def test_words_stand_out_from_the_screen(self):
        """배경을 기기 테마에 맡겼더니 답 칸과 색이 거의 같아 칸이 보이지 않았다(밝기 비 1.03)."""
        app = ET.parse(ROOT / "app/src/main/res/values/styles.xml").getroot().find("style[@name='App']")
        self.assertEqual({i.get("name"): i.text for i in app}.get("android:windowBackground"), "@android:color/white")
        chat = (ROOT / "app/src/main/java/kr/hc/phoneadb/ChatView.java").read_text()
        for box in re.search(r"i\.mine \? 0xff(\w{6}) : 0xff(\w{6})", chat).groups():
            light = [v / 12.92 if v <= 0.04045 else ((v + 0.055) / 1.055) ** 2.4 for v in (c / 255 for c in bytes.fromhex(box))]
            self.assertGreater(1.05 / (0.2126 * light[0] + 0.7152 * light[1] + 0.0722 * light[2] + 0.05), 1.15, box)

    def test_asks_to_see_the_speech_service(self):
        """안드로이드 11부터는 이 선언이 없으면 말하기를 쓸 수 없다. 안드로이드 10에서는 빠져도 드러나지 않는다."""
        seen = {a.get(A + "name") for a in self.root.findall("queries/intent/action")}
        self.assertIn("android.speech.RecognitionService", seen)

    def test_plain_http_is_only_for_the_test_build(self):
        self.assertEqual(self.app.get(A + "usesCleartextTraffic"), "false")
        self.assertEqual(self.app.get(A + "allowBackup"), "false")
        cfg = ET.parse(ROOT / "app/src/fake/res/xml/network_security_config.xml").getroot()
        self.assertEqual([d.text for d in cfg.iter("domain")], ["127.0.0.1"])
        self.assertIsNone(cfg.find("base-config"))
        self.assertFalse(list((ROOT / "app/src/main").rglob("network_security_config.xml")))

    def test_listening_service_names_both_kinds(self):
        bubble = next(s for s in self.app.iter("service") if s.get(A + "name") == ".BubbleService")
        self.assertEqual(set(bubble.get(A + "foregroundServiceType").split("|")), {"specialUse", "microphone"})

    def test_made_up_sound_is_only_in_the_test_build(self):
        """실제용에는 소리나 글을 지어내어 요청을 보내는 길이 없어야 한다."""
        fake = {f.stem for f in (ROOT / "app/src/fake/java").rglob("*.java")} - {"Parts"}
        self.assertTrue(fake)
        for part in ("main", "release"):
            for f in (ROOT / "app/src" / part).rglob("*"):
                if f.suffix in (".java", ".xml"):
                    self.assertNotIn(f.stem, fake)
                    self.assertNotRegex(f.read_text(), r"\b(%s)\b|phoneadb\.fake" % "|".join(fake), f.name)
        opened = {c.get(A + "name"): c.get(A + "permission")
                  for c in ET.parse(ROOT / "app/src/fake/AndroidManifest.xml").getroot().find("application")
                  if c.get(A + "exported") != "false"}
        self.assertEqual(opened, {".FakeCommand": "android.permission.DUMP"})

    def test_no_outside_libraries(self):
        gradle = (ROOT / "app/build.gradle").read_text()
        self.assertNotRegex(gradle, r"(implementation|api|compileOnly|runtimeOnly)\b")

    def test_scripts_hold_no_address_and_always_name_the_device(self):
        for f in (ROOT / "scripts").glob("*.sh"):
            text = f.read_text()
            self.assertNotRegex(text, r"\d+\.\d+\.\d+\.\d+", f.name)
            for line in text.splitlines():
                if re.search(r"(^|[\s\"/(])adb\"?\s", line) and not line.lstrip().startswith("#"):
                    self.assertIn('-s "$DEVICE"', line, f"{f.name}: {line}")


if __name__ == "__main__":
    unittest.main()
