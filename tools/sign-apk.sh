#!/usr/bin/env bash
# Signs one APK with the suite key and refuses the result unless the certificate
# matches the pinned fingerprint. The password is read from SUITE_KEY_PASSWORD or the terminal.
set -euo pipefail
umask 077
source "$(dirname "$0")/env.sh"

[[ $# == 2 ]] || die "usage: sign-apk.sh input.apk output.apk"
KEY="$SIGNING_DIR/suite.p12"
PIN="$SIGNING_DIR/certificate.sha256"
SIGNER=${APKSIGNER:-apksigner}
[[ -f "$KEY" && -f "$PIN" ]] || die "suite signing key not found in $SIGNING_DIR (create it once with tools/init-signing.sh)"
if [[ -z ${SUITE_KEY_PASSWORD:-} ]]; then
    read -r -s -p 'Suite signing password: ' SUITE_KEY_PASSWORD </dev/tty; printf '\n' >/dev/tty
fi
[[ -n $SUITE_KEY_PASSWORD ]] || die "empty password"
export SUITE_KEY_PASSWORD

T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
"$SIGNER" sign --ks "$KEY" --ks-key-alias suite --ks-pass env:SUITE_KEY_PASSWORD --key-pass env:SUITE_KEY_PASSWORD \
    --out "$T/signed.apk" "$1"
"$SIGNER" verify --print-certs "$T/signed.apk" > "$T/verify"
actual=$(awk '/certificate SHA-256 digest: / {print tolower($NF)}' "$T/verify" | sort -u)
expected=$(tr -d '[:space:]' < "$PIN" | tr '[:upper:]' '[:lower:]')
[[ $actual =~ ^[0-9a-f]{64}$ && $actual == "$expected" ]] || die "signing certificate does not match the pinned suite fingerprint"
rm -f -- "$2"
mv "$T/signed.apk" "$2"
