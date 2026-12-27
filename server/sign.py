"""지문 열쇠(P-256)의 서명을 확인한다. 서명 글의 모양은 앱의 AllowText.build() 와 같다."""
import base64
import binascii
import subprocess
import tempfile

OPENSSL = "/usr/bin/openssl"
HEAD = bytes.fromhex("3059301306072a8648ce3d020106082a8648ce3d030107034200" "04")      # P-256 공개 열쇠 DER 의 앞부분
P = 2**256 - 2**224 + 2**192 + 2**96 - 1
B = 0x5AC635D8AA3A93E7B3EBBD55769886BC651D06B0CC53B0F63BCE3C3E27D2604B


def text(device, card, risk, what):
    return "\n".join(("phoneadb-allow-v1", device, card, risk, what))


def is_key(der):
    """앱이 보내는 모양의 P-256 공개 열쇠이고 점이 곡선 위에 있는지"""
    if len(der) != len(HEAD) + 64 or not der.startswith(HEAD):
        return False
    x, y = int.from_bytes(der[-64:-32], "big"), int.from_bytes(der[-32:], "big")
    return x < P and y < P and (y * y - (x * x * x - 3 * x + B)) % P == 0


def unpack(b64):
    """base64 글을 푼다. 글이 아니거나 깨졌으면 빈 값"""
    try:
        return base64.b64decode(b64, validate=True) if isinstance(b64, str) else b""
    except (ValueError, binascii.Error):
        return b""


def good(der, message, sig):
    raw = unpack(sig)
    if not raw:
        return False
    with tempfile.TemporaryDirectory() as d:
        pem = f"-----BEGIN PUBLIC KEY-----\n{base64.encodebytes(der).decode()}-----END PUBLIC KEY-----\n"
        for name, data in (("pub", pem.encode()), ("sig", raw)):
            with open(f"{d}/{name}", "wb") as f:
                f.write(data)
        done = subprocess.run([OPENSSL, "dgst", "-sha256", "-verify", f"{d}/pub", "-signature", f"{d}/sig"],
                              input=message.encode(), capture_output=True, timeout=10)
        return done.returncode == 0
