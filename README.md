# phoneadb-bubble

A floating Android bubble for talking to an AI agent that operates your phone.

Tap the bubble once and it keeps listening. Say what you want ("open Chrome and find the news"), and the app sends the text to your own server, where an agent does the work over adb. Progress, questions and answers appear next to the bubble, on top of whatever app you are using.

**This repository is only the Android client.** It does nothing useful without a server that speaks the small JSON protocol below. The author's server and agent (Claude, driving the phone over adb from a Mac) are not included. A fake server is included so you can run and test the app without them.

## What it does

- **Bubble over any app.** Drag it anywhere, or drop it on the bottom strip to turn it off. It comes back after a reboot.
- **Hands-free listening.** Speech is recognized in Korean. A request is sent after 1.5 seconds of silence. Saying "멈춰" (stop) stops the current job, and "마이크 꺼 / 켜" (mic off / on) pauses and resumes listening.
- **Typed requests.** Long-press the bubble for a text box.
- **Fingerprint approval.** When the server asks before a risky step (payment, security, deletion, sending), the app shows a card. Approving signs the exact request with a P-256 key in Android Keystore that only a fingerprint unlocks, so the server can check who approved what.
- **Safe retries.** Every request has an id. If the connection drops, the same id is sent again so the server can deliver it once.
- **Notifications and history.** You are told when a job finishes, stalls or needs you, and you can scroll back through past conversations.
- **Helpers for the agent.** adb-only commands type Korean text and move the bubble out of the way of a tap. See [docs/app-commands.md](docs/app-commands.md) (Korean).

The app is plain Java on the Android framework, with no third-party libraries.

## Limits

- You have to provide the server and the agent.
- The interface and the voice commands are Korean only.
- Continuous listening needs Android 13 or later and Google's speech recognizer or an on-device one. The app itself installs on Android 10 or later.
- Fingerprint approval only knows the Galaxy S9 and S23 series. Add other models in `AllowText.device()`.
- The app has no login. Keep your server on a private network or put your own access control in front of it.
- It is a personal project, not a store release.

## Test and build

Tests need JDK 17 or later, Python 3 and OpenSSL at `/usr/bin/openssl`. No phone is needed.

```sh
scripts/test.sh
```

Building needs JDK 17, Gradle 8.7 and the Android SDK (platform 34, build-tools 34.0.0).

```sh
export ANDROID_HOME=/path/to/android-sdk
scripts/build.sh fake                                          # talks to the fake server
PHONEADB_SERVER=https://your-server.example scripts/build.sh   # fake and release, plus lint
```

APKs go to `build/apk/`. Without a key they are signed with the Android debug key. Run `scripts/make-key.sh` first to create your own; `keystore/` is ignored by git.

To try the app with the fake server:

```sh
python3 tests/fake_server.py
DEVICE=<name from "adb devices"> scripts/install.sh fake
```

The fake build uses made-up sound and a fake recognizer for continuous listening.

## Server protocol

| Request | Purpose |
|---|---|
| `GET /api/phone/state` | Current job, progress, pending approval, last answer |
| `GET /api/phone/history?before=<id>` | Past conversation, one page at a time |
| `POST /api/phone/request` `{text, rid, voice}` | Send a request |
| `POST /api/phone/stop` | Stop the current job |
| `POST /api/phone/answer` `{id, allow, sig}` | Allow or refuse a risky step |
| `POST /api/phone/key` `{device, pub}` | Register the fingerprint key |

[tests/fake_server.py](tests/fake_server.py) is a working example of the exact format.

## 한국어 요약

휴대폰 화면 위에 뜨는 말풍선으로 AI 에이전트에게 말이나 글로 일을 시키는 안드로이드 앱입니다. 한 번 누르면 계속 듣고, 진행 상황과 답을 말풍선 옆에 보여 줍니다. 결제나 삭제처럼 위험한 일은 확인 카드를 띄우고, 지문으로 허용해야 진행합니다.

이 저장소에는 안드로이드 앱만 있습니다. 실제로 쓰려면 위 형식을 따르는 서버와 에이전트를 직접 준비해야 하며, 시험용 가짜 서버가 들어 있습니다. 화면과 음성 명령은 한국어만 지원합니다. 계속 듣기는 안드로이드 13 이상에서 되고, 지문 허용은 갤럭시 S9과 S23 계열에서만 됩니다.
