"""xAI Responses API 를 부른다. 형식: https://docs.grok.com/developers/rest-api-reference/inference/responses

열쇠는 요청 머리에만 쓴다. 오류 글이나 기록에는 열쇠와 서버가 보낸 본문을 넣지 않는다.
"""
import http.client
import json
import time
import urllib.error
import urllib.request

URL = "https://api.grok.com/v1"
MODEL = "grok-4.7"
BUSY = (429, 500, 502, 503, 504, 529)
TIMEOUT = 90


class GrokError(Exception):
    """Grok 의 답을 받지 못했다. 글은 사용자에게 그대로 보인다."""


class _Stay(urllib.request.HTTPRedirectHandler):
    """다른 주소로 열쇠를 들고 따라가지 않는다."""

    def redirect_request(self, *_args):
        return None


class Grok:
    def __init__(self, key, model=MODEL, url=URL, pause=2.0, log=None):
        if not key or not key.isascii() or not key.isprintable() or " " in key:
            raise GrokError("XAI_API_KEY 형식이 맞지 않습니다.")
        self._key, self.model, self.url, self.pause, self.log = key, model, url, pause, log
        self.opener = urllib.request.build_opener(_Stay)

    def ask(self, instructions, items, tools, cache_key):
        """지금까지의 input 을 보내고 output 목록을 받는다. 받은 목록은 바꾸지 말고 다음 input 뒤에 그대로 붙인다."""
        body = json.dumps({
            "model": self.model, "instructions": instructions, "input": items, "tools": tools,
            "tool_choice": "auto", "parallel_tool_calls": False, "store": False, "include": ["reasoning.encrypted_content"],
            "reasoning": {"effort": "low"}, "max_output_tokens": 8000, "prompt_cache_key": cache_key}).encode()
        try:
            data = json.loads(self._post(body))
            output = data["output"]
            if not isinstance(output, list) or not all(isinstance(i, dict) for i in output):
                raise TypeError
        except (ValueError, KeyError, TypeError):
            raise GrokError("Grok 의 답을 읽지 못했습니다.") from None
        self._count(data.get("usage"))
        return output

    def _post(self, body):
        for last in (False, True):
            req = urllib.request.Request(self.url + "/responses", body, {"Authorization": f"Bearer {self._key}", "Content-Type": "application/json"})
            try:
                with self.opener.open(req, timeout=TIMEOUT) as r:
                    return r.read(16 << 20)
            except urllib.error.HTTPError as e:
                e.close()
                code = e.code
            except (OSError, http.client.HTTPException):
                raise GrokError("Grok 서버에 연결하지 못했습니다. 컴퓨터의 인터넷을 확인해 주세요.") from None
            if last or code not in BUSY:
                break
            time.sleep(self.pause)
        why = {400: "요청이나 XAI_API_KEY 가 맞지 않습니다", 401: "XAI_API_KEY 가 맞지 않습니다", 403: "이 XAI_API_KEY 로는 쓸 수 없습니다",
               404: "모델 이름이나 주소가 맞지 않습니다", 429: "요청이 너무 많거나 한도를 넘었습니다"}.get(code, "잠시 뒤에 다시 해 주세요")
        raise GrokError(f"Grok 이 답하지 않았습니다. {why}. (오류 {code})")

    def _count(self, u):
        """쓴 토큰과 돈만 적는다. 요청과 화면의 글은 적지 않는다."""
        if self.log and isinstance(u, dict):
            cached = (u.get("input_tokens_details") or {}).get("cached_tokens", 0)
            cost = f", ${u['cost_in_usd_ticks'] / 1e10:.4f}" if isinstance(u.get("cost_in_usd_ticks"), (int, float)) else ""
            self.log(f"Grok: input {u.get('input_tokens')} tokens ({cached} cached), output {u.get('output_tokens')}{cost}")
