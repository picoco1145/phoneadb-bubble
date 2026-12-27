#!/bin/bash
# 이 앱의 서명 키를 한 번만 만든다. 이미 있으면 그대로 둔다. 비밀번호는 화면에 나오지 않는다.
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
mkdir -p keystore
chmod 700 keystore
if [ -e keystore/phoneadb.jks ] && [ -e keystore/keystore.properties ]; then
  echo "이미 있는 키를 씁니다."
  exit 0
elif [ -e keystore/phoneadb.jks ] || [ -e keystore/keystore.properties ]; then
  echo "키와 비밀번호 파일 가운데 하나만 있습니다. keystore 폴더를 확인하세요. 아무것도 바꾸지 않았습니다."
  exit 1
fi
pass=$(/usr/bin/openssl rand -hex 24)
STOREPASS="$pass" "${JAVA_HOME:+$JAVA_HOME/bin/}keytool" -genkeypair -keystore keystore/phoneadb.jks -storetype PKCS12 \
  -storepass:env STOREPASS -alias phoneadb -keyalg RSA -keysize 3072 -validity 10950 -dname "CN=phoneadb bubble"
printf 'storePassword=%s\nkeyPassword=%s\nkeyAlias=phoneadb\n' "$pass" "$pass" > keystore/keystore.properties
chmod 600 keystore/*
echo "키를 만들었습니다."
