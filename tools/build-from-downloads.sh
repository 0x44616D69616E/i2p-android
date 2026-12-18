#!/usr/bin/env bash
# Termux helper: takes the newest i2p-android source archive from Downloads, unpacks it
# into ~/i2p-android-development/i2p-android (keeping an existing Git checkout's history),
# then builds and signs. Uncommitted changes in the checkout are saved to a backup first.
#
#   bash build-from-downloads.sh [archive.zip]
set -euo pipefail
umask 022

DOWNLOADS=${DOWNLOADS:-/sdcard/Download}
DEST=${I2P_ANDROID_DIR:-$HOME/i2p-android-development/i2p-android}

die() { printf 'error: %s\n' "$*" >&2; exit 1; }

[[ -d $DOWNLOADS && -r $DOWNLOADS ]] || die "cannot read $DOWNLOADS; run termux-setup-storage, allow access, then retry"
command -v unzip >/dev/null || pkg install -y unzip </dev/null

if [[ $# -ge 1 ]]; then
    ZIP=$1
else
    ZIP=$(ls -t "$DOWNLOADS"/i2p-android*.zip 2>/dev/null | head -n 1 || true)
fi
[[ -n ${ZIP:-} && -f $ZIP ]] || die "no i2p-android*.zip found in $DOWNLOADS"
printf 'Source archive: %s\n' "$ZIP"
unzip -tq "$ZIP" >/dev/null || die "the archive is damaged"

STAGE=$(mktemp -d "${TMPDIR:-/tmp}/i2p-android.XXXXXXXX")
trap 'rm -rf "$STAGE"' EXIT
unzip -q "$ZIP" -d "$STAGE"
SRC=$(dirname "$(find "$STAGE" -maxdepth 2 -name version.properties -print -quit)")
[[ -f $SRC/settings.gradle.kts && -f $SRC/tools/build.sh ]] || die "the archive does not contain the i2p-android project"

mkdir -p "$DEST"
if [[ -d $DEST/.git ]] && [[ -n $(git -C "$DEST" status --porcelain 2>/dev/null) ]]; then
    BACKUP="$(dirname "$DEST")/$(basename "$DEST")-backup-$(date +%Y%m%d-%H%M%S).tar.gz"
    tar -C "$DEST" --exclude=./.git --exclude='./*/build' --exclude=./build --exclude=./.gradle \
        --exclude=./.kotlin --exclude=./dist -czf "$BACKUP" . || die "could not back up uncommitted changes"
    printf 'Uncommitted changes found; the previous tree was saved to %s\n' "$BACKUP"
fi
# Replace everything except Git metadata, so the checkout can be committed and pushed afterwards.
find "$DEST" -mindepth 1 -maxdepth 1 ! -name .git -exec rm -rf {} +
cp -a "$SRC/." "$DEST/"
find "$DEST/tools" -name '*.sh' -exec chmod 755 {} +
printf 'Project updated in %s\n' "$DEST"

exec bash "$DEST/tools/build.sh"
