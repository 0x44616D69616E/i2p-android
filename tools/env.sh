# Shared settings for the build and release tools. Sourced, not executed.

REPO_SLUG="0x44616D69616E/i2p-android"
REPO_URL="https://github.com/$REPO_SLUG"
APPS=(Umbra Hush Veil Shadowboard)
VEIL_ABIS=(arm64-v8a armeabi-v7a)

GRADLE_VERSION=9.3.1
GRADLE_SHA256=b266d5ff6b90eada6dc3b20cb090e3731302e553a27c5d3e4df1f0d76beaff06
PLATFORM_VERSION=37.0
PLATFORM_ZIP=platform-37.0_r01.zip
PLATFORM_SHA256=19bdcf42de0cb0e9500a27da6833fc30cdd49a7ec690aa5cabaa0ef893af9ebe
BUILD_TOOLS_VERSION=36.0.0

SIGNING_DIR="${SUITE_SIGNING_DIR:-$HOME/.local/share/i2p-suite/signing}"
# SHA-256 of the certificate that signs official releases.
OFFICIAL_CERT_SHA256=8895bcfc9c9883ecd7d36e8b02543a87333940527baf5c3a8fee882316c80847

die() { printf 'error: %s\n' "$*" >&2; exit 1; }
step() { printf '\n\033[1;35m==>\033[0m \033[1m%s\033[0m\n' "$*"; }

read_version() {
    local root=$1 v
    v=$(sed -n 's/^versionName=//p' "$root/version.properties" | tr -d '[:space:]')
    [[ $v =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "version.properties must contain versionName=MAJOR.MINOR.PATCH"
    printf '%s' "$v"
}

# Module directory and Gradle project for an application name.
module_of() { printf '%s' "${1,,}"; }

# Veil ships one APK per ABI. The 64-bit build carries the plain name.
veil_asset() {
    if [[ $2 == arm64-v8a ]]; then printf 'Veil-v%s.apk' "$1"; else printf 'Veil-v%s-%s.apk' "$1" "$2"; fi
}

# The release asset file names for a version, one per line.
release_assets() {
    local v=$1 app
    for app in "${APPS[@]}"; do
        if [[ $app == Veil ]]; then
            local abi
            for abi in "${VEIL_ABIS[@]}"; do printf '%s\n' "$(veil_asset "$v" "$abi")"; done
        else
            printf '%s-v%s.apk\n' "$app" "$v"
        fi
    done
}

BUILD_TOOLS_ZIP=build-tools_r36_linux.zip
BUILD_TOOLS_SHA256=5d9ac77fb6ff43d9da518a337b4fcf8f9097113df531d99ccefe80ef7ce8250b

# Downloads $1 to $2 and verifies its SHA-256 against $3.
fetch_verified() {
    curl -fL --retry 3 --connect-timeout 30 --proto '=https' --tlsv1.2 "$1" -o "$2.part"
    printf '%s  %s\n' "$3" "$2.part" | sha256sum -c --status || { rm -f "$2.part"; die "checksum mismatch for $1"; }
    mv "$2.part" "$2"
}
