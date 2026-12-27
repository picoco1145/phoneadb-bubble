#!/bin/bash
# 순수 로직과 가짜 서버 시험을 모두 돌린다. 폰은 쓰지 않는다. JDK 17 이상과 python3 가 있어야 한다.
set -euo pipefail
cd "$(dirname "$0")/.."
JAVA=${JAVA_HOME:+$JAVA_HOME/bin/}
work=build/test
mkdir -p "$work"
server=
trap '[ -z "$server" ] || kill "$server" 2>/dev/null || true' EXIT

for f in scripts/*.sh; do bash -n "$f"; done
python3 -B tests/test_fake_server.py
python3 -B tests/test_manifest.py

"${JAVA}javac" --release 17 -Xlint:all -Werror -encoding UTF-8 -d "$work/classes" \
  app/src/main/java/kr/hc/phoneadb/core/*.java tests/java/*.java
: > "$work/address"
python3 -B tests/fake_server.py 0 > "$work/address" & server=$!
for _ in $(seq 100); do [ -s "$work/address" ] && break; sleep 0.05; done
"${JAVA}java" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "$work/classes" CoreTest "$(sed 's/.*://' "$work/address")"
echo "모든 시험을 통과했습니다."
