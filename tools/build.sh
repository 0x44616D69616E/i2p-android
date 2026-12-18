#!/usr/bin/env bash
# Builds, tests and signs all four apps. Works in Termux and on Linux.
#
#   tools/build.sh            build into the default output folder
#   OUTPUT_DIR=/path tools/build.sh
#
# In Termux the APKs go to the shared Downloads folder; elsewhere to dist/.
set -euo pipefail
umask 077
ROOT=$(cd "$(dirname "$0")/.." && pwd)
source "$ROOT/tools/env.sh"
cd "$ROOT"

VERSION=$(read_version "$ROOT")
TERMUX=false
[[ -n ${TERMUX_VERSION:-} || ${PREFIX:-} == *com.termux* ]] && TERMUX=true

if $TERMUX; then
    OUT=${OUTPUT_DIR:-/sdcard/Download}
    [[ -d $OUT && -w $OUT ]] || die "cannot write to $OUT; run termux-setup-storage, allow access, then retry"
else
    OUT=${OUTPUT_DIR:-$ROOT/dist}
fi
mkdir -p "$OUT"

step "Checking tools"
if $TERMUX; then
    need=()
    command -v java >/dev/null && command -v keytool >/dev/null || need+=(openjdk-21)
    for p in curl unzip git; do command -v $p >/dev/null || need+=($p); done
    command -v aapt2 >/dev/null && command -v zipalign >/dev/null || need+=(aapt)
    command -v apksigner >/dev/null || need+=(apksigner)
    if ((${#need[@]})); then pkg install -y "${need[@]}" </dev/null; fi
fi
for c in java keytool curl unzip sha256sum; do command -v $c >/dev/null || die "$c not found"; done

export ANDROID_HOME=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}
export ANDROID_SDK_ROOT=$ANDROID_HOME
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT

P="$ANDROID_HOME/platforms/android-$PLATFORM_VERSION"
if [[ ! -s $P/android.jar ]]; then
    step "Installing Android platform $PLATFORM_VERSION"
    fetch_verified "https://dl.google.com/android/repository/$PLATFORM_ZIP" "$T/platform.zip" "$PLATFORM_SHA256"
    unzip -q "$T/platform.zip" -d "$T/platform"
    J=$(find "$T/platform" -name android.jar -type f -print -quit)
    [[ -n $J ]] || die "android.jar missing from platform archive"
    mkdir -p "$P"
    cp -a "$(dirname "$J")/." "$P/"
fi
BT="$ANDROID_HOME/build-tools/$BUILD_TOOLS_VERSION"
if [[ ! -f $BT/source.properties ]]; then
    step "Installing Android build tools $BUILD_TOOLS_VERSION"
    fetch_verified "https://dl.google.com/android/repository/$BUILD_TOOLS_ZIP" "$T/build-tools.zip" "$BUILD_TOOLS_SHA256"
    unzip -q "$T/build-tools.zip" -d "$T/build-tools"
    S=$(find "$T/build-tools" -name source.properties -maxdepth 2 -print -quit)
    [[ -n $S ]] || die "build tools archive is incomplete"
    mkdir -p "$BT"
    cp -a "$(dirname "$S")/." "$BT/"
fi

GRADLE=gradle
if ! gradle --version 2>/dev/null | grep -q "^Gradle $GRADLE_VERSION\$"; then
    G="$HOME/.local/opt/gradle-$GRADLE_VERSION"
    if [[ ! -x $G/bin/gradle ]]; then
        step "Installing Gradle $GRADLE_VERSION"
        fetch_verified "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip" "$T/gradle.zip" "$GRADLE_SHA256"
        mkdir -p "$HOME/.local/opt"
        unzip -q "$T/gradle.zip" -d "$HOME/.local/opt"
    fi
    GRADLE="$G/bin/gradle"
fi

SIGNER=$(command -v apksigner || true)
ALIGNER=$(command -v zipalign || true)
[[ -n $SIGNER ]] || SIGNER="$BT/apksigner"
[[ -n $ALIGNER ]] || ALIGNER="$BT/zipalign"
{ "$ALIGNER" 2>&1 || true; } | grep -qi usage || die "zipalign is not runnable"

[[ -f $SIGNING_DIR/suite.p12 && -f $SIGNING_DIR/certificate.sha256 ]] ||
    die "suite signing key not found in $SIGNING_DIR (create it once with tools/init-signing.sh)"
# A password left in the environment from an earlier session is never reused.
unset SUITE_KEY_PASSWORD
read -r -s -p 'Suite signing password: ' SUITE_KEY_PASSWORD </dev/tty; printf '\n' >/dev/tty
export SUITE_KEY_PASSWORD
trap 'rm -rf "$T"; unset SUITE_KEY_PASSWORD' EXIT
keytool -list -keystore "$SIGNING_DIR/suite.p12" -storetype PKCS12 -storepass:env SUITE_KEY_PASSWORD -alias suite >/dev/null 2>&1 ||
    die "the password does not unlock the suite key"

step "Preparing the bundled i2pd router"
bash tools/prepare-router.sh

step "Building $VERSION"
ARGS=(--no-daemon --console=plain)
if $TERMUX; then
    mem_kb=$(awk '/MemTotal/ {print $2}' /proc/meminfo)
    heap_mb=$(( mem_kb * 45 / 100 / 1024 ))
    (( heap_mb > 3072 )) && heap_mb=3072
    (( heap_mb < 1536 )) && heap_mb=1536
    ARGS+=(--max-workers=2 "-Dorg.gradle.jvmargs=-Xmx${heap_mb}m -XX:MaxMetaspaceSize=768m -Dfile.encoding=UTF-8"
        "-Pandroid.aapt2FromMavenOverride=$(command -v aapt2)")
    [[ ${I2P_ANDROID_LINT:-0} == 1 ]] || ARGS+=(-Psuite.skipLintVital=true)
fi
"$GRADLE" "${ARGS[@]}" testDebugUnitTest assembleRelease

step "Signing"
mkdir -p "$T/out"
AAPT2=$(command -v aapt2 || printf '%s' "$BT/aapt2")
IFS=. read -r vmaj vmin vpat <<<"$VERSION"
VERSION_CODE=$(( 10#$vmaj * 1000000 + 10#$vmin * 1000 + 10#$vpat ))
package_of() {
    case $1 in
        Umbra) echo org.veil.router ;; Hush) echo org.hush.messenger ;;
        Veil) echo org.veil.browser ;; Shadowboard) echo org.shadowboard.app ;;
    esac
}
sign() {
    local input=$1 name=$2 package=$3 badge
    [[ -f $input ]] || die "missing build output $input"
    "$ALIGNER" -f -p 4 "$input" "$T/aligned.apk"
    APKSIGNER="$SIGNER" bash tools/sign-apk.sh "$T/aligned.apk" "$T/out/$name"
    "$ALIGNER" -c -p 4 "$T/out/$name" >/dev/null || die "$name is not aligned"
    unzip -tq "$T/out/$name" >/dev/null
    badge=$("$AAPT2" dump badging "$T/out/$name" 2>/dev/null) || die "cannot read $name"
    badge=${badge%%$'\n'*}
    [[ $badge == *"name='$package'"* && $badge == *"versionCode='$VERSION_CODE'"* && $badge == *"versionName='$VERSION'"* ]] ||
        die "$name does not carry $package $VERSION ($VERSION_CODE)"
    printf '  %-36s %s %s (%s)\n' "$name" "$package" "$VERSION" "$VERSION_CODE"
}
for app in "${APPS[@]}"; do
    m=$(module_of "$app")
    if [[ $app == Veil ]]; then
        for abi in "${VEIL_ABIS[@]}"; do
            sign "$m/build/outputs/apk/release/$m-$abi-release-unsigned.apk" "$(veil_asset "$VERSION" "$abi")" "$(package_of "$app")"
        done
    else
        sign "$m/build/outputs/apk/release/$m-release-unsigned.apk" "$app-v$VERSION.apk" "$(package_of "$app")"
    fi
done
(
    cd "$T/out"
    for f in *.apk; do sha256sum -- "$f" > "$f.sha256"; done
    sha256sum -- *.apk > "SHA256SUMS-v$VERSION.txt"
)

umask 022
for f in "$T"/out/*; do
    cp -f "$f" "$OUT/"
done
(cd "$OUT" && sha256sum -c --quiet "SHA256SUMS-v$VERSION.txt") || die "copies in $OUT do not match the signed APKs"

CERT=$(tr -d '[:space:]' < "$SIGNING_DIR/certificate.sha256" | tr '[:upper:]' '[:lower:]')
step "Done"
printf 'Signed APKs and checksums for v%s are in %s:\n' "$VERSION" "$OUT"
sed 's/^/  /' "$T/out/SHA256SUMS-v$VERSION.txt"
printf '\nSigning certificate SHA-256: %s\n' "$CERT"
if [[ $CERT == "$OFFICIAL_CERT_SHA256" ]]; then
    echo 'This is the official suite certificate.'
else
    echo 'This is not the official suite certificate. These APKs cannot update official installs, and official releases cannot update them.'
fi
