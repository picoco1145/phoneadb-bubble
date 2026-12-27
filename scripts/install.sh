#!/bin/bash
# 고른 기기에 설치한다. 쓰는 법: DEVICE=<adb devices 에 나온 이름> scripts/install.sh [fake|release]
set -euo pipefail
cd "$(dirname "$0")/.."
kind=${1:-fake}
case "$kind" in fake|release) ;; *) echo "fake 나 release 만 고를 수 있습니다."; exit 1 ;; esac
: "${DEVICE:?DEVICE 에 설치할 기기의 이름을 적어 주세요.}"
adb -s "$DEVICE" install -r "build/apk/app-$kind.apk"
adb -s "$DEVICE" shell appops set kr.hc.phoneadb SYSTEM_ALERT_WINDOW allow
adb -s "$DEVICE" shell pm grant kr.hc.phoneadb android.permission.RECORD_AUDIO
if [ "$kind" = fake ]; then adb -s "$DEVICE" reverse tcp:18790 tcp:18790; fi
