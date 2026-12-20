#!/usr/bin/env bash
# SPDX-License-Identifier: AGPL-3.0-or-later
set -euo pipefail
tools="${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/34.0.0"
cert="$(dirname "$0")/../signing/takip-release.pem"
apk=${1:?Provide the APK path}
expected=$(openssl x509 -in "$cert" -outform DER | sha256sum | cut -d' ' -f1)
info=$("$tools/apksigner" verify --verbose --print-certs "$apk")
printf '%s\n' "$info"
grep -Fxq "Signer #1 certificate SHA-256 digest: $expected" <<< "$info"
grep -Fxq 'Number of signers: 1' <<< "$info"
"$tools/zipalign" -c -p 4 "$apk"
manifest=$("$tools/aapt" dump badging "$apk")
grep "^package: name='takip.assistant' " <<< "$manifest"
grep -Fxq "application-label:'Takip'" <<< "$manifest"
if grep -q '^application-debuggable' <<< "$manifest"; then
    echo 'Refusing a debug APK' >&2
    exit 1
fi
sha256sum "$apk"
