#!/usr/bin/env bash
# The key is provided outside the repo. No debug fallback for a stable build.
set -euo pipefail
umask 077
: "${ANDROID_HOME:?}" "${STORE_PASSWORD:?}" "${KEY_PASSWORD:?}" "${KEY_ALIAS:?}"
signer="$ANDROID_HOME/build-tools/35.0.0/apksigner"
unsigned=app/build/outputs/apk/release/app-release-unsigned.apk
dest=${1:-Base.apk}
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
if [[ -n "${KEYSTORE_FILE:-}" ]]; then
    key=$KEYSTORE_FILE
else
    key="$tmp/base.p12"
    printf '%s' "${KEYSTORE_BASE64:?Missing release keystore}" | base64 -d > "$key"
fi
"$signer" sign --ks "$key" --ks-key-alias "$KEY_ALIAS" --ks-pass env:STORE_PASSWORD \
    --key-pass env:KEY_PASSWORD --out "$tmp/Base.apk" "$unsigned"
"$signer" verify --verbose --print-certs "$tmp/Base.apk" > "$tmp/signature"
actual=$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' "$tmp/signature")
[[ "$actual" == "$(cat ci/release.sha256)" ]] || { echo "Unexpected release certificate" >&2; exit 1; }
cat "$tmp/signature"
mv "$tmp/Base.apk" "$dest"
