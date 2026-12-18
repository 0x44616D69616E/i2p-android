#!/usr/bin/env bash
# Creates the suite signing key once. All four apps must be signed with the same key:
# Umbra grants guard access only to suite apps that carry its signature.
set -euo pipefail
umask 077
source "$(dirname "$0")/env.sh"

command -v keytool >/dev/null || die "keytool not found (install openjdk-21)"
mkdir -p "$SIGNING_DIR"
chmod 700 "$SIGNING_DIR"
[[ ! -e "$SIGNING_DIR/suite.p12" && ! -e "$SIGNING_DIR/certificate.sha256" ]] ||
    die "signing material already exists in $SIGNING_DIR; refusing to overwrite it"

T=$(mktemp -d "$SIGNING_DIR/.init.XXXXXXXX")
trap 'rm -rf "$T"; unset PW PW2' EXIT
read -r -s -p 'New suite key password (12 characters or more): ' PW </dev/tty; printf '\n' >/dev/tty
read -r -s -p 'Repeat password: ' PW2 </dev/tty; printf '\n' >/dev/tty
[[ ${#PW} -ge 12 && "$PW" == "$PW2" ]] || die "passwords are too short or do not match"
export PW
keytool -genkeypair -noprompt -keystore "$T/suite.p12" -storetype PKCS12 -storepass:env PW -keypass:env PW \
    -alias suite -keyalg RSA -keysize 4096 -sigalg SHA256withRSA -validity 10000 -dname 'CN=I2P Suite'
keytool -exportcert -keystore "$T/suite.p12" -storepass:env PW -alias suite -file "$T/certificate.der"
sha256sum "$T/certificate.der" | cut -d ' ' -f 1 > "$T/certificate.sha256"
mv -n "$T/suite.p12" "$SIGNING_DIR/suite.p12"
mv -n "$T/certificate.sha256" "$SIGNING_DIR/certificate.sha256"
chmod 600 "$SIGNING_DIR/suite.p12" "$SIGNING_DIR/certificate.sha256"
printf 'Suite certificate SHA-256: %s\n' "$(cat "$SIGNING_DIR/certificate.sha256")"
echo 'Back up the key and its password offline. Never commit the key or leave it in shared storage.'
