#!/usr/bin/env bash
# Downloads the published release assets and checks that each one is byte-identical
# to the locally built copy and signed with the official suite certificate. Read-only.
#
#   tools/verify-release.sh [directory with the local APKs]
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
source "$ROOT/tools/env.sh"

VERSION=$(read_version "$ROOT")
TAG="v$VERSION"
LOCAL=${1:-/sdcard/Download}
[[ -d $LOCAL ]] || LOCAL="$ROOT/dist"
SIGNER=$(command -v apksigner || true)
[[ -n $SIGNER ]] || SIGNER="${ANDROID_HOME:-$HOME/android-sdk}/build-tools/$BUILD_TOOLS_VERSION/apksigner"
W=$(mktemp -d)
trap 'rm -rf "$W"' EXIT

failed=0
while IFS= read -r asset; do
    url="$REPO_URL/releases/download/$TAG/$asset"
    if ! curl -fsSL --retry 2 "$url" -o "$W/$asset"; then
        printf '%-36s NOT PUBLISHED\n' "$asset"; failed=1; continue
    fi
    cert=$("$SIGNER" verify --print-certs "$W/$asset" | sed -n 's/.*certificate SHA-256 digest: //p' | tr '[:upper:]' '[:lower:]' | sort -u)
    if [[ $cert != "$OFFICIAL_CERT_SHA256" ]]; then
        printf '%-36s WRONG CERTIFICATE\n' "$asset"; failed=1; continue
    fi
    if [[ -f $LOCAL/$asset ]] && ! cmp -s "$LOCAL/$asset" "$W/$asset"; then
        printf '%-36s DIFFERS FROM LOCAL COPY\n' "$asset"; failed=1; continue
    fi
    printf '%-36s OK  %s\n' "$asset" "$(sha256sum "$W/$asset" | cut -d ' ' -f 1)"
done < <(release_assets "$VERSION")
curl -fsSL "$REPO_URL/releases/download/$TAG/SHA256SUMS-$TAG.txt" -o "$W/sums" && (cd "$W" && sha256sum -c --quiet sums) ||
    { echo "SHA256SUMS-$TAG.txt missing or inconsistent"; failed=1; }
((failed == 0)) || die "release $TAG is not complete"
echo "Release $TAG verified."
