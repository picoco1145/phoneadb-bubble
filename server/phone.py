"""adb 로 폰의 화면을 읽고 조작한다. 정해진 명령만 있고, 임의의 셸 명령을 돌리는 길은 없다.

adb shell 은 받은 글을 폰의 셸이 다시 해석한다. 그래서 낱말마다 따옴표로 감싸고, 바깥에서 온 값은 형식도 따로 확인한다.
"""
import base64
import re
import shlex
import subprocess
import time
import unicodedata
import xml.etree.ElementTree as ET
from typing import NamedTuple

BUBBLE = "kr.hc.phoneadb"
DUMP = "/data/local/tmp/phoneadb-bubble-ui.xml"
SERIAL = re.compile(r"[A-Za-z0-9][\w.:\-]*", re.A)
PACKAGE = re.compile(r"[A-Za-z]\w*(\.[A-Za-z]\w*)+", re.A)
MAX_TYPE = 2000                             # 말풍선 앱이 한 번에 받는 글자 수
MAX_TEXT, MAX_SCREEN = 200, 12_000          # 요소 하나와 화면 하나에서 보내는 글자 수
MODELS = {"SM-G960": "s9", "SM-S911": "s23", "SM-S916": "s23", "SM-S918": "s23"}      # 앱의 AllowText.device() 와 같다
# 유니코드 분류로는 걸러지지 않지만 화면에 보이지 않는 글자. 앱의 Chars.hasControl() 이 거절한다.
BLANK = re.compile("[\u034f\u115f\u1160\u17b4\u17b5\u180b-\u180f\u3164\ufe00-\ufe0f\uffa0\U000e0000-\U000e0fff]")


class PhoneError(Exception):
    """폰을 읽거나 조작하지 못했다. 글은 Grok 과 사용자에게 그대로 보인다."""


def clean(text):
    """줄바꿈과 보이지 않는 글자를 없앤 한 줄. 화면의 글이 우리 형식을 흉내 내거나 확인 카드의 글을 속이지 못하게 한다."""
    text = "".join(" " if c.isspace() else c for c in BLANK.sub("", text))
    return " ".join("".join(c for c in text if unicodedata.category(c) not in ("Cc", "Cf", "Cs", "Co", "Cn")).split())


class Node(NamedTuple):
    text: str
    desc: str
    id: str
    cls: str
    clickable: bool
    editable: bool
    password: bool
    focused: bool
    bounds: tuple                           # 왼쪽, 위, 오른쪽, 아래
    inside: tuple                           # 안에 든 요소의 번호

    @property
    def center(self):
        x1, y1, x2, y2 = self.bounds
        return (x1 + x2) // 2, (y1 + y2) // 2

    @property
    def name(self):
        return self.text or self.desc

    def same(self, other):
        return self[:7] == other[:7]


class Screen:
    """uiautomator 가 읽은 화면 하나."""

    def __init__(self, raw):
        start, end = raw.find("<hierarchy"), raw.rfind("</hierarchy>")
        if start < 0 or end < 0 or "<!" in raw:
            raise PhoneError("could not read the screen (uiautomator gave no layout)")
        try:
            root = ET.fromstring(raw[start:end + len("</hierarchy>")])
        except ET.ParseError:
            raise PhoneError("could not read the screen (broken layout)") from None
        self.nodes = []
        for top in root:
            self._add(top)
        first = root.find("node")
        if first is None or not self.nodes and first.get("package") != BUBBLE:
            raise PhoneError("the screen has nothing to read")
        self.app = clean(first.get("package", ""))
        self.size = self._bounds(first)[2:]

    @staticmethod
    def _bounds(at):
        m = re.fullmatch(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", at.get("bounds", ""))
        return tuple(map(int, m.groups())) if m else (0, 0, 0, 0)

    def _add(self, at):
        """요소와 그 안의 요소를 더하고 번호들을 돌려준다. 말풍선 앱의 것은 뺀다."""
        if at.get("package") == BUBBLE:
            return []
        i, b = len(self.nodes), self._bounds(at)
        seen = b[0] < b[2] and b[1] < b[3]
        self.nodes += [None] * seen
        inside = [n for child in at for n in self._add(child)]
        if not seen:
            return inside
        cls, password = clean(at.get("class", "")).rsplit(".", 1)[-1], at.get("password") == "true"
        self.nodes[i] = Node("" if password else clean(at.get("text", "")), clean(at.get("content-desc", "")),
                             clean(at.get("resource-id", "")).rsplit("/", 1)[-1], cls, at.get("clickable") == "true",
                             "EditText" in cls or password, password, at.get("focused") == "true", b, tuple(inside))
        return [i, *inside]

    def lines(self):
        """Grok 에게 보여 줄 글. 한 줄에 요소 하나이고 [번호] 로 가리킨다."""
        out, left = [], MAX_SCREEN
        for i, n in enumerate(self.nodes):
            if not (n.name or n.clickable or n.editable):
                continue
            name = n.name.replace('"', "'")
            line = f'[{i}] {n.cls} "{name[:MAX_TEXT]}{"…" * (len(name) > MAX_TEXT)}"'
            line += f" id={n.id}" * bool(n.id) + " clickable" * n.clickable + " focused" * n.focused + " password" * n.password
            left -= len(line)
            if left < 0:
                return [*out, "(more elements were left out; scroll or look for something more specific)"]
            out.append(line)
        return out

    def find(self, node):
        """다른 때 읽은 요소를 이 화면에서 찾는다. 어느 것인지 확실하지 않으면 None"""
        same = [n for n in self.nodes if n.same(node)]
        there = [n for n in same if n.bounds == node.bounds]
        return there[0] if there else same[0] if len(same) == 1 else None

    def looks(self):
        """보이는 글과 자리. 허용을 받는 사이에 화면이 달라졌는지 견준다."""
        return self.app, [(n[:7], n.bounds) for n in self.nodes]


class Phone:
    def __init__(self, serial, run=subprocess.run, pause=0.8):
        if not SERIAL.fullmatch(serial):
            raise PhoneError("DEVICE must be a name shown by 'adb devices'")
        self.serial, self.run, self.pause = serial, run, pause

    def _adb(self, how, *words):
        try:
            done = self.run(["adb", "-s", self.serial, how, shlex.join(words)], stdin=subprocess.DEVNULL, capture_output=True, timeout=25)
        except FileNotFoundError:
            raise PhoneError("adb is not installed on the computer") from None
        except subprocess.TimeoutExpired:
            raise PhoneError("adb did not answer in time") from None
        if done.returncode:
            raise PhoneError("adb failed: " + clean(done.stderr.decode("utf-8", "replace"))[:200])
        return done.stdout.decode("utf-8", "replace")

    def _shell(self, *words):
        return self._adb("shell", *words)

    def _bubble(self, action, *extra):
        """말풍선 앱에 명령을 보내고 (결과 번호, 글)을 받는다. docs/app-commands.md"""
        out = self._shell("am", "broadcast", "-f", "0x10000000", "-n", f"{BUBBLE}/.CommandReceiver", "-a", f"{BUBBLE}.{action}", *extra)
        m = re.search(r'Broadcast completed: result=(-?\d+)(?:, data="(.*)")?', out)
        if not m:
            raise PhoneError("the bubble app did not answer")
        return int(m[1]), clean(m[2] or "")

    def name(self):
        """지문 허용에 쓰는 기기 이름. 앱이 모르는 기종이면 빈 글"""
        model = self._shell("getprop", "ro.product.model").strip()
        return next((v for k, v in MODELS.items() if model.startswith(k)), "")

    def read(self):
        out = self._adb("exec-out", "uiautomator", "dump", "/dev/tty")
        if "</hierarchy>" not in out:                       # 기종에 따라 /dev/tty 로는 나오지 않는다
            out = self._shell("uiautomator", "dump", DUMP)
            if "dumped" not in out or "ERROR" in out:       # 앞서 읽은 파일이 남아 있을 수 있다
                raise PhoneError("could not read the screen (it may still be moving, or the app hides its layout)")
            out = self._shell("cat", DUMP)
        return Screen(out)

    def _clear(self, x, y):
        """누를 자리에서 말풍선을 비킨다. 0 은 앱이 받지 못했다는 뜻이므로 가리는 것도 없다."""
        code, why = self._bubble("AVOID", "--ei", "x", str(x), "--ei", "y", str(y))
        if code not in (0, 1):
            raise PhoneError(f"the bubble app is in the way ({why})")

    def tap(self, at):
        x, y = (max(0, int(v)) for v in at)
        self._clear(x, y)
        self._shell("input", "tap", str(x), str(y))
        time.sleep(self.pause)

    def scroll(self, down, size):
        x, top, bottom = size[0] // 2, size[1] * 3 // 10, size[1] * 7 // 10
        a, b = (bottom, top) if down else (top, bottom)
        self._clear(x, a)
        self._shell("input", "swipe", str(x), str(a), str(x), str(b), "400")
        time.sleep(self.pause)

    def back(self):
        self._shell("input", "keyevent", "4")
        time.sleep(self.pause)

    def home(self):
        self._shell("input", "keyevent", "3")
        time.sleep(self.pause)

    @staticmethod
    def check_text(text):
        if not text.strip() or len(text) > MAX_TYPE or any(unicodedata.category(c) in ("Cc", "Cs", "Zl", "Zp") for c in text):
            raise PhoneError(f"text must be one line of 1 to {MAX_TYPE} characters without control characters")

    def type(self, text):
        self.check_text(text)
        self._shell("ime", "enable", f"{BUBBLE}/.HangulIme")
        self._shell("ime", "set", f"{BUBBLE}/.HangulIme")
        code, why = self._bubble("TYPE", "--es", "b64", base64.b64encode(text.encode()).decode())
        if code != 1:
            raise PhoneError(f"the bubble app did not type the text ({why or 'it is not installed or was force-stopped'})")
        time.sleep(self.pause)

    def apps(self):
        """켤 수 있는 앱의 {패키지: 액티비티}"""
        out = self._shell("cmd", "package", "query-activities", "--brief", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER")
        found = re.findall(r"^\s*([\w.]+)/([\w.$]+)\s*$", out, re.A | re.M)
        return {p: a for p, a in reversed(found) if PACKAGE.fullmatch(p) and p != BUBBLE}

    def open(self, package):
        activity = self.apps().get(package) if PACKAGE.fullmatch(package) else None
        if not activity:
            raise PhoneError("no such app; call list_apps and use one of its package names")
        self._shell("am", "start", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
                    "-f", "0x10200000", "-n", f"{package}/{activity}")
        time.sleep(self.pause)
