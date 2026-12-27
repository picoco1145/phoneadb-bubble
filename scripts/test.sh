#!/bin/bash
# 순수 로직과 서버 시험을 모두 돌린다. 폰과 xAI 는 쓰지 않는다. JDK 17 이상과 python3 가 있어야 한다.
# 서로 얽히지 않은 시험은 동시에 돌린다. 하나라도 실패하면 실패로 끝난다.
set -euo pipefail
cd "$(dirname "$0")/.."
JAVA=${JAVA_HOME:+$JAVA_HOME/bin/}
work=build/test
mkdir -p "$work"

java_tests() {
  set -e
  "${JAVA}javac" --release 17 -Xlint:all -Werror -encoding UTF-8 -d "$work/classes" \
    app/src/main/java/kr/hc/phoneadb/core/*.java tests/java/*.java
  : > "$work/address"
  python3 -B tests/fake_server.py 0 > "$work/address" & server=$!
  trap 'kill "$server" 2>/dev/null || true' EXIT
  for _ in $(seq 100); do [ -s "$work/address" ] && break; sleep 0.05; done
  "${JAVA}java" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "$work/classes" CoreTest "$(sed 's/.*://' "$work/address")"
}

for f in scripts/*.sh; do bash -n "$f"; done
names=(test_fake_server test_manifest test_grok_phone test_grok_server java)
pids=()
for n in "${names[@]}"; do
  if [ "$n" = java ]; then (java_tests); else python3 -B "tests/$n.py"; fi > "$work/$n.log" 2>&1 &
  pids+=($!)
done
trap 'kill "${pids[@]}" 2>/dev/null || true' EXIT
failed=
for i in "${!names[@]}"; do
  wait "${pids[$i]}" || failed="$failed ${names[$i]}"
  echo "== ${names[$i]}"
  cat "$work/${names[$i]}.log"
done
[ -z "$failed" ] || { echo "실패한 시험:$failed"; exit 1; }
echo "모든 시험을 통과했습니다."
