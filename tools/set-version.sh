#!/usr/bin/env bash
# Sets the suite version and updates every README download link to match.
#
#   tools/set-version.sh 1.0.1
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
source "$ROOT/tools/env.sh"
cd "$ROOT"

[[ $# == 1 && $1 =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "usage: set-version.sh MAJOR.MINOR.PATCH"
NEW=$1
OLD=$(read_version "$ROOT")
IFS=. read -r a b c <<<"$NEW"
(( a < 1000 && b < 1000 && c < 1000 )) || die "each version part must be below 1000"

printf 'versionName=%s\n' "$NEW" > version.properties
while IFS= read -r readme; do
    sed -i '/<!-- downloads:start -->/,/<!-- downloads:end -->/ s/v[0-9]\{1,3\}\.[0-9]\{1,3\}\.[0-9]\{1,3\}/v'"$NEW"'/g' "$readme"
done < <(find . -name README.md -not -path './*/build/*' -not -path './.git/*')

missing=0
while IFS= read -r asset; do
    grep -q "releases/download/v$NEW/$asset" README.md || { printf 'README.md has no link to %s\n' "$asset" >&2; missing=1; }
done < <(release_assets "$NEW")
(( missing == 0 )) || die "README download section is incomplete"
grep -q "^## $NEW" CHANGELOG.md || printf 'Note: add a "## %s" section to CHANGELOG.md before publishing.\n' "$NEW"
printf 'Version %s -> %s\n' "$OLD" "$NEW"
