#!/usr/bin/env bash
# Points the former per-app repositories at the monorepo by replacing their README.
# Their history and existing releases are left untouched. Archive them afterwards
# in each repository's settings if you want them read-only.
set -euo pipefail
source "$(dirname "$0")/env.sh"
command -v git >/dev/null || die "git not found"
OWNER=${REPO_SLUG%%/*}
W=$(mktemp -d)
trap 'rm -rf "$W"' EXIT

for app in "${APPS[@]}"; do
    step "$app"
    git clone -q --depth 1 "https://github.com/$OWNER/$app.git" "$W/$app"
    cat > "$W/$app/README.md" <<MD
# $app has moved

$app is now developed together with Umbra, Hush, Veil and Shadowboard in one repository:

**[$REPO_SLUG]($REPO_URL)**

Download the current release from [$REPO_SLUG releases]($REPO_URL/releases/latest).
Version 1.0.0 keeps the same application ID and signing certificate, so it installs as an update.

This repository is kept for history and is no longer maintained.
MD
    (
        cd "$W/$app"
        git add README.md
        if git diff --cached --quiet; then echo "already up to date"; exit 0; fi
        git commit -q -m "Point to the i2p-android repository"
        git push -q origin HEAD
        echo "updated"
    )
done
