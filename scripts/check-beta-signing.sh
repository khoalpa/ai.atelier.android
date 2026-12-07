#!/usr/bin/env bash
set -euo pipefail
work="$(mktemp -d)"
trap 'rm -f "$work/smoke.p12" "$work/smoke.apk" "$work/smoke.apk.sha256"; rmdir "$work"' EXIT
export ATELIER_KEYSTORE="$work/smoke.p12"
export ATELIER_KEY_ALIAS=atelier-ci-smoke
export ATELIER_STORE_PASSWORD=ci-disposable-key
export ATELIER_KEY_PASSWORD="$ATELIER_STORE_PASSWORD"
keytool -genkeypair -noprompt -storetype PKCS12 -keystore "$ATELIER_KEYSTORE" -alias "$ATELIER_KEY_ALIAS" \
    -storepass:env ATELIER_STORE_PASSWORD -keypass:env ATELIER_KEY_PASSWORD \
    -keyalg RSA -keysize 2048 -validity 1 -dname 'CN=AI Atelier CI smoke'
ATELIER_CERT_SHA256="$(keytool -exportcert -keystore "$ATELIER_KEYSTORE" -alias "$ATELIER_KEY_ALIAS" \
    -storepass:env ATELIER_STORE_PASSWORD | sha256sum | cut -d' ' -f1)"
export ATELIER_CERT_SHA256
bash scripts/sign-beta.sh app/build/outputs/apk/release/app-release-unsigned.apk "$work/smoke.apk"
(cd "$work" && sha256sum --check smoke.apk.sha256)
