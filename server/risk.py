"""조작이 위험한지 서버가 낱말로 한 번 더 본다. Grok 이 말한 위험은 올리기만 하고 내리지 못한다.

낱말 검사는 완전하지 않다. 놓치는 것보다 한 번 더 묻는 쪽으로 넉넉하게 잡았다.
"""
import re
import unicodedata

from phone import clean

RISKS = {"money": "결제·송금", "delete": "삭제", "security": "보안·계정", "send": "보내기"}
# 한국어는 빈칸을 없앤 글에서, 영어는 낱말 단위로 찾는다. 먼저 나온 종류가 이긴다.
WORDS = {
    "money": ("결제|송금|이체|구매|구입|주문|구독|충전|후원|출금|입금|지불|환전|매수|매도|바로사기",
              "pay|payment|buy|purchase|order|checkout|check out|subscribe|transfer|donate|withdraw|deposit|top up"),
    "delete": ("삭제|지우|초기화|제거|비우기|휴지통|포맷|탈퇴",
               "delete|remove|erase|uninstall|reset|clear|trash|wipe|discard|format"),
    "security": ("로그인|로그아웃|권한|비밀번호|암호|인증|설치|허용|동의|계정|보안|잠금|관리자",
                 "sign in|sign out|sign up|signin|log in|log out|login|logout|allow|permission|permissions|grant|authorize|password|passcode|"
                 "install|account|accounts|agree|verify|unlock|security"),
    "send": ("보내|전송|발송|전화|통화|게시|답장|공유|댓글|올리기|신청|제출|업로드|초대|등록",
             "send|call|dial|post|publish|reply|share|submit|tweet|comment|upload|invite"),
}
WORDS = {k: (re.compile(ko), re.compile(rf"\b({en})\b")) for k, (ko, en) in WORDS.items()}
# 그 자체로는 뜻이 없어 화면의 다른 글로 판단하는 단추
YES = re.compile(r"확인|예|네|계속|계속하기|다음|완료|시작|진행|적용|ok|okay|yes|continue|next|done|confirm|proceed|apply|got it")
SECRET = (re.compile("비밀번호|암호|인증번호|인증코드|보안코드|카드번호|주민등록번호|주민번호"),
          re.compile(r"\b(password|passcode|passwd|pin|otp|cvc|cvv|security code|verification code|card number)\b"))
BANKS = re.compile(r"bank|pay|wallet|card|finance|stock|securities|toss|coin|insurance|vending", re.I)


def _forms(text):
    """빈칸 없는 글과, btnSend·btn_send 를 낱말로 나눈 소문자 글"""
    text = clean(unicodedata.normalize("NFKC", text))
    words = re.sub(r"(?<=[a-z0-9])(?=[A-Z])|[\W_]+", " ", text).lower()
    return text.replace(" ", ""), words


def word(text):
    """글에 든 위험의 종류. 없으면 None"""
    tight, words = _forms(text)
    return next((k for k, (ko, en) in WORDS.items() if ko.search(tight) or en.search(words)), None)


def quote(text):
    """확인 카드에 쓸 글"""
    text = clean(text).replace('"', "'")
    return f'"{text[:80]}{"…" * (len(text) > 80)}"'


def secret(node):
    """비밀번호나 인증번호를 넣는 칸인지"""
    def hit(text):
        tight, words = _forms(text)
        return SECRET[0].search(tight) or SECRET[1].search(words)
    return node.password or node.editable and any(hit(t) for t in (node.text, node.desc, node.id))


def tap(screen, node, claimed):
    """요소를 누르는 위험과 카드에 쓸 글. 위험하지 않으면 (None, 글)"""
    x, y = node.center
    inside = [screen.nodes[i] for i in node.inside]
    # 누르는 자리에 겹친 요소가 대신 눌릴 수 있다. 화면을 다 덮는 바탕은 뺀다.
    under = [n for n in screen.nodes if n.clickable and n.bounds[0] <= x < n.bounds[2] and n.bounds[1] <= y < n.bounds[3]
             and n.bounds[2:] != screen.size]
    near = [node, *inside, *under]
    name = next((n.name for n in (node, *inside, *under) if n.name), "") or next((n.id for n in near if n.id), "")
    found = [word(t) for n in near for t in (n.text, n.desc, n.id)]
    risk = next((k for k in RISKS if k in found), None)
    what = f"{quote(name)} 누르기" if name else f"이름 없는 단추 누르기 ({x}, {y})"
    twins = [n for n in screen.nodes if n.clickable and n.name == node.name]
    if name and len(twins) > 1 and node in twins:
        what += f" ({len(twins)}개 가운데 {twins.index(node) + 1}번째)"
    if not risk and YES.fullmatch(clean(name).lower()):
        said = [n.name for n in screen.nodes if n.name and not n.editable and word(n.name)]
        if said:
            risk = word(said[0])
            what += f" - 화면의 글: {quote(said[0])}"
    if not risk and not name and not node.editable:
        risk = "security"                   # 무엇인지 알 수 없으면 묻는다
    return risk or (claimed if claimed in RISKS else None), what


def app(package, claimed):
    """앱을 여는 위험. 금융 앱으로 보이면 묻는다."""
    return "money" if BANKS.search(package) else claimed if claimed in RISKS else None, f"앱 열기: {package}"
