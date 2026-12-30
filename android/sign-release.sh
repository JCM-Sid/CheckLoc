#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
umask 077
keys="$HOME/.config/checkloc/signing"
sdk="${ANDROID_HOME:-$(sed -n 's/^sdk.dir=//p' local.properties)}"
tools="$sdk/build-tools/35.0.0"
mkdir -p "$keys"
if [[ ! -e "$keys/checkloc.p12" && ! -e "$keys/password" ]]; then
    openssl rand -hex 32 > "$keys/password"
    keytool -genkeypair -keystore "$keys/checkloc.p12" -storetype PKCS12 \
        -storepass:file "$keys/password" -alias checkloc -keyalg RSA \
        -keysize 3072 -validity 10000 -dname "CN=CheckLoc"
fi
./gradlew --max-workers=3 assembleRelease
output=app/build/outputs/apk/release
"$tools/apksigner" sign --ks "$keys/checkloc.p12" --ks-pass "file:$keys/password" \
    --out "$output/CheckLoc.apk" "$output/app-release-unsigned.apk"
"$tools/apksigner" verify --verbose --print-certs "$output/CheckLoc.apk"
sha256sum "$output/CheckLoc.apk"
