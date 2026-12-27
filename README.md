# phoneadb-bubble

A floating Android bubble for talking to an AI agent that operates your phone. You say what you want while using another app, the agent does the taps, and anything risky waits for your fingerprint.

<p align="center"><img src="docs/media/demo.gif" width="320" alt="Scripted demo: a request is spoken, a deletion waits for a fingerprint, and the result appears"></p>

<p align="center"><a href="docs/media/demo.mp4">Watch the sharper video (mp4, 32 seconds, no sound)</a></p>

| Bubble over another app | Listening | Risky step: your approval | Result |
|:---:|:---:|:---:|:---:|
| <img src="docs/media/1-bubble.png" width="200" alt="The bubble over a list of two alarms"> | <img src="docs/media/2-listening.png" width="200" alt="The bubble turns green and shows the words it heard"> | <img src="docs/media/3-confirm.png" width="200" alt="An approval card with refuse and allow buttons"> | <img src="docs/media/4-result.png" width="200" alt="A result card next to the bubble"> |
| It stays at the edge of the screen. | "Delete the nine o'clock weekend alarm." | "Allow? Delete. Press 'Delete' on the 9:00 AM screen." | "I deleted the Saturday and Sunday 9 AM alarm. The weekday 8:30 alarm is still there." |

*Demo video and pictures, not a real agent: they were made on an Android emulator with made-up alarms and speech. A script tapped the screen and sent the replies through the [fake server](tests/fake_server.py); no Grok or other AI model was involved. The emulator was added to `AllowText.device()` so that it could approve with a simulated fingerprint.*

### When it helps

- Your hands are busy: "Set an alarm for 7 tomorrow morning."
- You do not know where a setting is: "Make the text on the screen bigger."
- It takes many taps: "Delete my nine o'clock weekend alarm."

These are examples of requests, not test results. The app understands spoken Korean, so you would say them in Korean.

### How you use it

1. **Tap the bubble.** It turns green and keeps listening.
2. **Say what you want.** It is sent after 1.5 seconds of silence, and each step shows next to the bubble.
3. **Approve risky steps with your fingerprint.** Payment, security, deletion and sending wait on a card until you allow or refuse.
4. **Read the result** on the card next to the bubble.

### How it works

```mermaid
flowchart TD
  A["You speak"] --> B["Bubble app"]
  B --> C["Your server"]
  C --> D["AI agent"]
  D --> E{"Risky?"}
  E -->|No| F["adb taps<br>the phone"]
  E -->|Yes| G["Your<br>fingerprint"]
  G -->|Allowed| F
  F -->|Next step| D
  D -->|Done| H["Result card"]
```

## What is in this repository

Tap the bubble once and it keeps listening. Say what you want ("open Chrome and find the news"), and the app sends the text to your own server, where an agent does the work over adb. The included example server uses xAI's Grok as that agent. Progress, questions and answers appear next to the bubble, on top of the app you are using. Some screens can hide the bubble: in our emulator it did not show over the Files app, and we have not found out why.

The repository has two parts:

- **The Android app** (`app/`). It speaks the small JSON protocol below and works with any server that does.
- **An example Grok server** (`server/`). About 1,000 lines of Python, standard library only. Grok reads the screen and taps, types and scrolls through a fixed set of tools.

**Status:** the Grok server has only been tested against a fake xAI API and a fake adb. It has not yet been run with the real Grok API or a real phone. The author's daily setup uses the same app with a different, private server and agent (Claude), which is not included.

## What it does

- **Bubble over other apps.** Drag it anywhere, or drop it on the bottom strip to turn it off. It comes back after a reboot.
- **Hands-free listening.** Speech is recognized in Korean. A request is sent after 1.5 seconds of silence. Saying "멈춰" (stop) stops the current job, and "마이크 꺼 / 켜" (mic off / on) pauses and resumes listening.
- **Typed requests.** Long-press the bubble for a text box.
- **Fingerprint approval.** When the server asks before a risky step (payment, security, deletion, sending), the app shows a card. Approving signs the exact request with a P-256 key in Android Keystore that only a fingerprint unlocks, so the server can check who approved what.
- **Safe retries.** Every request has an id. If the connection drops, the same id is sent again so the server can deliver it once.
- **Notifications and history.** You are told when a job finishes, stalls or needs you, and you can scroll back through past conversations.
- **Helpers for the agent.** adb-only commands type Korean text and move the bubble out of the way of a tap. See [docs/app-commands.md](docs/app-commands.md) (Korean).

The app is plain Java on the Android framework, with no third-party libraries.

## Limits

- You need a computer with adb that stays connected to the phone, and your own xAI API key.
- The interface and the voice commands are Korean only.
- Continuous listening needs Android 13 or later and Google's speech recognizer or an on-device one. The app itself installs on Android 10 or later.
- Fingerprint approval only knows the Galaxy S9 and S23 series. Add other models in `AllowText.device()`.
- The app has no login. Keep your server on a private network or put your own access control in front of it.
- It is a personal project, not a store release.

## Run it with Grok

You need Python 3.9 or later, adb, OpenSSL at `/usr/bin/openssl`, an Android phone with USB debugging on, and an API key from [console.x.ai](https://console.x.ai) with credit on it. Build the app first (see [Test and build](#test-and-build)).

```sh
scripts/build.sh fake
DEVICE=<name from "adb devices"> scripts/install.sh fake       # also routes the phone's port 18790 to this computer

read -rs XAI_API_KEY && export XAI_API_KEY                     # paste the key; it stays out of your shell history
DEVICE=<name from "adb devices"> python3 server/grok_server.py
```

**Long-press the bubble and type a request.** The build named `fake` is simply the one that talks to `127.0.0.1:18790`, so it works with this server over USB. Its continuous listening uses made-up sound, so do not turn that on with the real server. To use your voice, put an HTTPS address that only you can reach (for example Tailscale Serve) in front of port 18790, build with `PHONEADB_SERVER=https://that-address`, and start the server with `PUBLIC_HOST=that-address`.

Optional settings: `GROK_MODEL` (default `grok-4.7`), `MAX_STEPS` (default 30 per request), `PORT`.

### What leaves your computer

**The text on your phone's screen is sent to xAI.** Every step sends the names and contents of what is on the screen: messages, names, notifications, whatever is visible, plus your requests, recent conversation and, when Grok looks for an app, the list of your apps. Screenshots are not sent. Password fields are blanked, but other private text is not. The server asks xAI not to store responses (`store: false`); xAI's [security FAQ](https://docs.grok.com/developers/faq/security) says requests may still be kept for 30 days for abuse checks. Do not use it on screens you would not share.

The API key is read only from `XAI_API_KEY`. The server does not write it to a file or a log and does not pass it to adb. The log shows token counts and cost, not screen text.

### How risky steps are held back

- Grok can only call these tools: read screen, tap, type, scroll, back, home, list apps, open app, finish. There is no shell tool, and every value is checked and quoted before it reaches adb.
- Payment, security, deletion and sending need your approval. Grok states the risk of each action, and the server checks button names and nearby text for Korean and English words on its own. Either one is enough to ask.
- The step runs only after the server verifies the fingerprint signature over that exact step. It is good for one action, expires after 120 seconds, and is dropped if the screen changed in the meantime.
- Password, PIN, one-time code and card number fields are never typed into.
- Screen text is passed to Grok as untrusted data, not as instructions.

These are safeguards, not guarantees. The word check can miss a button with an unusual or misleading name (an icon whose id says nothing, another language), and a page can still try to talk Grok into harmless-looking steps you did not ask for. It also asks more often than strictly needed. Stay near the phone, and try it first on one without payment apps.

- Only the Galaxy S9 and S23 series can approve with a fingerprint. On other models risky steps are always refused. Add a model in both `AllowText.device()` and `MODELS` in `server/phone.py`.
- The first fingerprint key to register is trusted until the server restarts. Compare the key name in the log if that matters to you.
- The server listens on 127.0.0.1 only and has no login.
- It cannot press Enter, take screenshots, or see apps that hide their layout (many games and video players). Conversations are kept in memory only.

### Cost

`grok-4.7` costs $2.00 per million input tokens ($0.50 when cached) and $6.00 per million output tokens for prompts under 200,000 tokens ([xAI pricing](https://docs.grok.com/developers/pricing), checked 2026-12-27). A request that takes ten calls is estimated at roughly $0.07 to $0.50, assuming 1,000 to 5,000 tokens per screen; the low end assumes most of the input is cached. This is arithmetic, not a measurement; the server prints the real cost of each call.

## Test and build

Tests need JDK 17 or later, Python 3 and OpenSSL at `/usr/bin/openssl`. No phone or API key is needed, and nothing is sent to xAI.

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

To try the app without Grok, use the fake server:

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

[tests/fake_server.py](tests/fake_server.py) is a small example of the exact format, and [server/grok_server.py](server/grok_server.py) is one that does the work.

## License

[Apache License 2.0](LICENSE).

## 한국어 요약

휴대폰 화면 위에 뜨는 말풍선으로 AI 에이전트에게 말이나 글로 일을 시키는 안드로이드 앱입니다. 한 번 누르면 계속 듣고, 진행 상황과 답을 말풍선 옆에 보여 줍니다. 결제나 삭제처럼 위험한 일은 확인 카드를 띄우고, 지문으로 허용해야 진행합니다. 말풍선이 보이지 않는 화면도 있습니다. 가상 폰의 Files 앱에서는 나타나지 않았고, 까닭은 아직 찾지 못했습니다.

사용하는 순서는 다음과 같습니다.

1. 말풍선을 누릅니다. 초록색으로 바뀌고 계속 듣습니다.
2. 시킬 일을 말합니다. 1.5초 동안 말이 없으면 보내고, 진행 상황을 말풍선 옆에 보여 줍니다.
3. 결제, 보안, 삭제, 보내기처럼 위험한 일은 확인 카드를 보고 지문으로 허용합니다.
4. 말풍선 옆에 뜨는 카드에서 결과를 봅니다.

맨 위의 영상과 사진은 안드로이드 가상 폰에서 지어낸 알람과 말로 찍은 시연용입니다. 화면 조작과 답은 정해 둔 대본이 가짜 서버로 보낸 것이며, Grok이나 다른 AI가 한 것이 아닙니다.

이 저장소에는 안드로이드 앱과, xAI의 Grok으로 폰을 조작하는 예제 서버(`server/`)가 있습니다. 자기 API 열쇠를 `XAI_API_KEY`에, 폰 이름을 `DEVICE`에 넣고 `python3 server/grok_server.py`로 켭니다. **폰 화면의 글이 xAI로 전송되므로** 남에게 보이면 안 되는 화면에서는 쓰지 마십시오. 예제 서버는 가짜 xAI와 가짜 adb로만 시험했고, 실제 Grok과 실제 폰으로는 아직 시험하지 않았습니다.

결제, 보안, 삭제, 보내기는 앱에서 지문으로 서명한 허용을 서버가 확인한 뒤에만 한 번 합니다. 다만 낱말로 위험을 알아보는 검사는 놓치는 것이 있을 수 있으므로 폰 곁에서 쓰십시오. 화면과 음성 명령은 한국어만 지원합니다. 계속 듣기는 안드로이드 13 이상에서 되고, 지문 허용은 갤럭시 S9과 S23 계열에서만 됩니다.
