# 말풍선 앱이 adb에서 받는 명령

서버(폰adb 도구)가 앱에 보내는 명령의 정본이다. 보내는 쪽에 `DUMP` 권한을 요구하므로 adb shell만 쓸 수 있다. 결과는 `Broadcast completed: result=N, data="..."` 한 줄로 온다. `result=0`은 앱이 명령을 받지 못했다는 뜻이다(앱이 없거나 강제로 멈춘 상태). `-f 0x10000000`(전경 대기열)을 꼭 붙인다. 빼면 다른 앱의 방송에 막혀 10초 넘게 늦을 수 있다.

## 한글 넣기

```
adb -s <기기> shell ime enable kr.hc.phoneadb/.HangulIme      # 기기마다 한 번
adb -s <기기> shell ime set kr.hc.phoneadb/.HangulIme
adb -s <기기> shell am broadcast -f 0x10000000 -n kr.hc.phoneadb/.CommandReceiver -a kr.hc.phoneadb.TYPE --es b64 <UTF-8 글의 base64>
```

- 글자 칸을 먼저 누르고 나서 쓴다. 칸과 이어질 때까지 앱이 3초까지 기다린다.
- 성공은 `result=1`, `count=<글자 수>`이다. 약 0.3초 뒤 쓰던 키보드로 스스로 돌아간다.
- 글을 보내지 않으면 10초 뒤 스스로 돌아간다. adb가 끊겨도 돌아간다.

거절은 `result=2`, `refused=<이유>`이다.

| 이유 | 뜻 |
|---|---|
| `empty`, `bad-base64`, `bad-utf8` | 글이 비었거나 깨졌다 |
| `control-char` | 줄바꿈, 제어 문자, 또는 폭 없는 빈칸처럼 보이지 않는 문자가 있다. 이모지는 된다 |
| `too-long` | 너무 길다 |
| `no-ime` | 입력기가 켜지지 않았다 |
| `no-field` | 글자 칸이 이어져 있지 않다 |
| `password` | 비밀번호 칸이다 |

## 비키기

```
adb -s <기기> shell am broadcast -f 0x10000000 -n kr.hc.phoneadb/.CommandReceiver -a kr.hc.phoneadb.AVOID --ei x <X> --ei y <Y>
```

좌표는 `input tap`과 같은 실제 화면 좌표다. 답을 받은 뒤에 누른다. 일하는 동안에는 뒤이어 뜨는 카드도 마지막으로 알린 자리를 덮지 않는다. 쉬는 동안에는 10초 뒤 사용자가 둔 자리로 돌아간다.

| 결과 | 뜻 |
|---|---|
| `1 ok` | 그 자리가 비었다 |
| `1 off` | 말풍선이 꺼져 있어 가리는 것이 없다 |
| `2 refused=no-point` | 좌표가 없다 |
| `2 refused=input-open` | 입력창이나 지문 창이 열려 있다. 누르지 않는다 |
| `2 refused=stuck` | 1초 안에 비키지 못했다. 누르지 않는다 |

## 듣기 점검

```
adb -s <기기> shell am broadcast -f 0x10000000 -n kr.hc.phoneadb/.CommandReceiver -a kr.hc.phoneadb.HEAR
adb -s <기기> shell am broadcast -f 0x10000000 -n kr.hc.phoneadb/.CommandReceiver -a kr.hc.phoneadb.HEAR --es file <폰 안의 소리 파일>
```

마이크를 켜지 않고, 계속 듣기를 켜거나 끄지 않고, 서버로 아무것도 보내지 않는다.

**인자가 없으면** `result=1`과 지금 상태를 돌려준다.

```
bubble=on hearing=HEARING rest=none mic=allowed google=installed device=installed sound=-9600mB | events: 23:12:10 on; …
```

| 칸 | 뜻 |
|---|---|
| `bubble` | 말풍선이 떠 있으면 `on`, 아니면 `off` |
| `hearing` | `OFF` 꺼짐, `HEARING` 듣는 중, `SPEAKING` 말을 받는 중, `RESTING` 쉬는 중, `WAITING` "마이크 켜"를 기다리는 중 |
| `rest` | 쉬는 까닭. `CARD` 카드, `WINDOW` 입력창이나 지문 창, `SCREEN` 화면 꺼짐이나 잠금, `CALL` 통화, `OTHER` 다른 앱의 녹음, `SOUND` 폰 소리, `OFFLINE` 맥 연결 끊김. 쉬지 않으면 `none` |
| `mic` | 마이크 권한. `allowed` 또는 `denied` |
| `google`, `device` | 구글 인식기와 기기 안 인식기가 깔려 있으면 `installed`, 없으면 `missing` |
| `sound` | 폰이 내는 소리의 크기. 조용하면 `-9600mB`이고, 재지 못하면 `error(…)`이다 |
| `events` | 최근 사건 40개. 들은 글은 없고 글자 수만 있다 |

**`file`을 주면** 그 소리를 두 인식기에 하나씩 넣고 인식기마다 걸린 시간, 오류 번호, 알아들은 글을 돌려준다. 파일은 16kHz 모노 PCM16이고 머리말(WAV 헤더)이 없어야 하며, 앱이 읽을 수 있는 자리에 있어야 한다. 인식기가 앱을 거절하지 않도록 점검하는 동안에만 서비스에 마이크 자격을 더하며, 녹음은 하지 않는다. 답은 9초 안에 온다. 답이 없으면 `error=no-answer`이고, 인식기가 없으면 `google missing`처럼 나온다.

```
google ms=2310 error=0 text=… | device ms=640 error=0 text=…
```

거절은 `result=2`, `refused=<이유>`이다.

| 이유 | 뜻 |
|---|---|
| `old-android` | Android 13보다 낮다 |
| `no-permission` | 마이크 권한이 없다 |
| `off` | 말풍선이 꺼져 있다 |
| `hearing` | 계속 듣기가 켜져 있다. 끄고 다시 한다 |
| `background` | 시스템이 지금은 앱에 마이크 자격을 주지 않는다 |
| `too-long` | 소리가 6초보다 길다 |
| `unreadable` | 파일이 없거나 앱이 읽을 수 없다 |
