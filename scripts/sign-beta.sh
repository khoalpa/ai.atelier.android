#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 2 ]]; then
    echo "Usage: bash scripts/sign-beta.sh unsigned.apk output.apk" >&2
    exit 2
fi

: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
: "${ATELIER_KEYSTORE:?Set the keystore path}"
: "${ATELIER_KEY_ALIAS:?Set the key alias}"
: "${ATELIER_STORE_PASSWORD:?Set the keystore password}"
: "${ATELIER_KEY_PASSWORD:?Set the key password}"
: "${ATELIER_CERT_SHA256:?Set the expected signing certificate SHA-256}"

sdk="$ANDROID_HOME/build-tools/36.0.0"
expected="$(printf '%s' "$ATELIER_CERT_SHA256" | tr -d ':' | tr '[:upper:]' '[:lower:]')"
if [[ ! "$expected" =~ ^[a-f0-9]{64}$ ]]; then
    echo "Invalid signing certificate SHA-256" >&2
    exit 2
fi

work="$(mktemp -d)"
trap 'rm -f "$work/aligned.apk" "$work/signed.apk"; rmdir "$work"' EXIT
"$sdk/zipalign" -P 16 -f 4 "$1" "$work/aligned.apk"
"$sdk/apksigner" sign --ks "$ATELIER_KEYSTORE" --ks-key-alias "$ATELIER_KEY_ALIAS" \
    --ks-pass env:ATELIER_STORE_PASSWORD --key-pass env:ATELIER_KEY_PASSWORD \
    --v4-signing-enabled false --out "$work/signed.apk" "$work/aligned.apk"
verification="$("$sdk/apksigner" verify --verbose --print-certs "$work/signed.apk")"
actual="$(printf '%s\n' "$verification" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')"
if [[ "$actual" != "$expected" ]]; then
    echo "Unexpected signing certificate" >&2
    exit 1
fi
"$sdk/zipalign" -c -P 16 4 "$work/signed.apk"
cp "$work/signed.apk" "$2"
(cd "$(dirname "$2")" && sha256sum "$(basename "$2")" > "$(basename "$2").sha256")
printf '%s\n' "$verification"
