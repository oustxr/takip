#!/usr/bin/env bash
# SPDX-License-Identifier: AGPL-3.0-or-later
# Build with ./gradlew assembleRelease first. Supply your own keystore and password file.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
tools="${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/34.0.0"
input=app/build/outputs/apk/release/app-release-unsigned.apk
out="${1:-app/build/outputs/apk/release/Takip.apk}"
: "${TAKIP_KEYSTORE:?Set TAKIP_KEYSTORE to the path to your PKCS12 file}"
: "${TAKIP_PASSWORD_FILE:?Set TAKIP_PASSWORD_FILE to a local password file}"
test -f "$input"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
"$tools/zipalign" -p -f 4 "$input" "$work/aligned.apk"
"$tools/apksigner" sign --ks "$TAKIP_KEYSTORE" --ks-type PKCS12 \
  --ks-key-alias "${TAKIP_ALIAS:-takip}" --ks-pass "file:$TAKIP_PASSWORD_FILE" \
  --key-pass "file:$TAKIP_PASSWORD_FILE" --out "$work/Takip.apk" "$work/aligned.apk"
"$tools/apksigner" verify --verbose --print-certs "$work/Takip.apk"
"$tools/zipalign" -c -p 4 "$work/Takip.apk"
cp "$work/Takip.apk" "$out"
sha256sum "$out"
