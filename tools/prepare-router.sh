#!/usr/bin/env bash
# Downloads the pinned i2pd Android release, verifies it and installs the binaries
# and reseed certificates into the router-binary module.
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION=3.0.0
SHA256=38b7ab84347153bd048134d6d2a13a7582a70b0c90d2e63261608223e752b9d6
URL="https://github.com/PurpleI2P/i2pd-android/releases/download/$VERSION/i2pd_${VERSION}_android_binary.zip"
CACHE="${I2P_ANDROID_CACHE:-$HOME/.cache/i2p-android}"
ZIP="$CACHE/i2pd_${VERSION}_android_binary.zip"
MODULE=router-binary/src/main

verify() { printf '%s  %s\n' "$SHA256" "$1" | sha256sum -c --status; }

mkdir -p "$CACHE"
if ! verify "$ZIP" 2>/dev/null; then
    curl -fL --retry 3 --connect-timeout 30 "$URL" -o "$ZIP.tmp"
    verify "$ZIP.tmp" || { echo "i2pd archive checksum mismatch; refusing to continue." >&2; rm -f "$ZIP.tmp"; exit 1; }
    mv "$ZIP.tmp" "$ZIP"
fi
unzip -tq "$ZIP"

rm -rf "$MODULE/jniLibs" "$MODULE/assets"
for pair in arm64-v8a:aarch64 armeabi-v7a:armv7l x86_64:x86_64; do
    abi=${pair%:*}
    arch=${pair#*:}
    mkdir -p "$MODULE/jniLibs/$abi"
    out="$MODULE/jniLibs/$abi/librouter_i2pd.so"
    unzip -p "$ZIP" "i2pd-$arch" > "$out"
    [[ "$(od -An -tx1 -N4 "$out" | tr -d ' \n')" == 7f454c46 ]] || { echo "Unexpected binary for $abi" >&2; exit 1; }
done
mkdir -p "$MODULE/assets"
unzip -oq "$ZIP" 'certificates/*' -d "$MODULE/assets"
[[ -n "$(find "$MODULE/assets/certificates/reseed" -type f -print -quit)" ]] || { echo "Reseed certificates missing" >&2; exit 1; }
echo "i2pd $VERSION prepared for arm64-v8a, armeabi-v7a and x86_64."
