#!/bin/bash
# APK 를 만들어 build/apk/ 에 둔다. JDK 17, Gradle 8.7, Android SDK(ANDROID_HOME)가 있어야 한다.
# 쓰는 법: [PHONEADB_SERVER=https://미러-주소] scripts/build.sh [fake]
#   fake 를 붙이면 시험용만 빨리 만들고, 없으면 실제용과 린트까지 한다.
set -euo pipefail
cd "$(dirname "$0")/.."
case "${1:-all}" in
  fake) kinds="fake"; tasks=":app:assembleFake" ;;
  all) kinds="fake release"; tasks=":app:assembleFake :app:assembleRelease :app:lintRelease" ;;
  *) echo "fake 만 붙일 수 있습니다."; exit 1 ;;
esac
: "${ANDROID_HOME:?ANDROID_HOME 에 Android SDK 자리를 적어 주세요.}"
[ -z "${JAVA_HOME:-}" ] || export PATH="$JAVA_HOME/bin:$PATH"     # apksigner 는 PATH 의 java 를 쓴다
gradle=${GRADLE:-gradle}
command -v "$gradle" >/dev/null || { echo "Gradle 8.7 을 설치하거나 GRADLE 에 실행 파일의 자리를 적어 주세요."; exit 1; }
[ -f keystore/keystore.properties ] || echo "서명 키가 없어 디버그 키로 서명합니다. 자기 키를 쓰려면 먼저 scripts/make-key.sh 를 실행하세요."
[ "$kinds" = fake ] || [ -n "${PHONEADB_SERVER:-}" ] || echo "PHONEADB_SERVER 가 없어 실제용 앱에 자리표시 주소가 들어갑니다."
# shellcheck disable=SC2086
"$gradle" --console=plain -q ${PHONEADB_SERVER:+"-PphoneadbServer=$PHONEADB_SERVER"} $tasks
mkdir -p build/apk
tools=$ANDROID_HOME/build-tools/34.0.0
for kind in $kinds; do
  apk=app/build/outputs/apk/$kind/app-$kind.apk
  printf '== %s\n' "$kind"
  "$tools/aapt" dump badging "$apk" | grep -E '^(package|sdkVersion|targetSdkVersion|uses-permission|application-debuggable)'
  "$tools/apksigner" verify --print-certs "$apk" | grep SHA-256
  cp "$apk" build/apk/
done
