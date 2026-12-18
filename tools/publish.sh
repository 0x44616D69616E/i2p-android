#!/usr/bin/env bash
# Preflights, commits and pushes a release, then creates and pushes its annotated tag.
# Run it after tools/build.sh and after testing the APKs on a device.
# It never force-pushes, never moves an existing tag and never uploads release assets.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
source "$ROOT/tools/env.sh"
cd "$ROOT"
export GIT_PAGER=cat

command -v git >/dev/null || die "git not found (pkg install git)"
VERSION=$(read_version "$ROOT")
TAG="v$VERSION"

if [[ ! -d .git ]]; then
    step "Connecting this folder to $REPO_URL"
    git init -q -b main
    git remote add origin "$REPO_URL.git"
    git fetch -q origin
    if git rev-parse -q --verify origin/main >/dev/null; then
        git reset -q origin/main
        git branch -q --set-upstream-to=origin/main main
    fi
fi
git config user.name >/dev/null && git config user.email >/dev/null ||
    die 'set your Git identity first: git config --global user.name "Name"; git config --global user.email "you@example.com"'

step "Preflight for $TAG"
git fetch origin --tags
if git rev-parse -q --verify '@{u}' >/dev/null; then
    [[ $(git rev-parse HEAD) == "$(git rev-parse '@{u}')" ]] || die "local branch and upstream differ; inspect with git status -sb"
fi
! git show-ref --verify --quiet "refs/tags/$TAG" || die "tag $TAG already exists"
[[ -z $(git ls-remote --tags origin "refs/tags/$TAG") ]] || die "tag $TAG already exists on origin"
grep -q "^## $VERSION\$" CHANGELOG.md || die "CHANGELOG.md has no section for $VERSION"
while IFS= read -r asset; do
    grep -q "releases/download/$TAG/$asset" README.md || die "README.md does not link $asset; run tools/set-version.sh $VERSION"
done < <(release_assets "$VERSION")

git add -A
staged=$(git diff --cached --name-only)
[[ -n $staged ]] || die "nothing to commit"
while IFS= read -r f; do
    case $f in
        *.p12|*.jks|*.keystore|*.pem|*.key|*.apk|*.aab|*.idsig|local.properties)
            git reset -q
            die "refusing to commit $f" ;;
    esac
done <<<"$staged"
git diff --cached --check || { git reset -q; die "whitespace errors in the staged changes"; }
git --no-pager diff --cached --stat | tail -n 40

printf '\nReview the full change with: git --no-pager diff --cached\n'
read -r -p "Commit, push main and push tag $TAG to $REPO_SLUG? [y/N] " answer </dev/tty
[[ ${answer,,} == y ]] || { git reset -q; die "cancelled; nothing was committed"; }

git commit -q -m "Release $TAG"
git push origin HEAD:main
git tag -a "$TAG" -m "Release $TAG"
git push origin "refs/tags/$TAG"

NOTES="$ROOT/dist/release-notes-$TAG.md"
[[ -d /sdcard/Download && -w /sdcard/Download ]] && NOTES="/sdcard/Download/release-notes-$TAG.md"
mkdir -p "$(dirname "$NOTES")"
CERT=$OFFICIAL_CERT_SHA256
[[ -s $SIGNING_DIR/certificate.sha256 ]] && CERT=$(tr -d '[:space:]' < "$SIGNING_DIR/certificate.sha256")
{
    awk -v v="$VERSION" '$0 == "## "v {on=1; next} /^## / {on=0} on' CHANGELOG.md
    printf '\n### Verification\n\n'
    printf 'All APKs are signed with the suite certificate. Its SHA-256 fingerprint is:\n\n```\n%s\n```\n\n' "$CERT"
    printf 'Check a download with `apksigner verify --print-certs` and against `SHA256SUMS-%s.txt`.\n' "$TAG"
} > "$NOTES"

step "Pushed $TAG"
cat <<MSG
Create the release in your browser:
  $REPO_URL/releases/new?tag=$TAG

Title:       $TAG
Description: $NOTES
Upload from Downloads:
$(release_assets "$VERSION" | sed 's/^/  /; p; s/$/.sha256/')
  SHA256SUMS-$TAG.txt

If a step above failed, inspect before retrying:
  git status -sb; git --no-pager log -3 --oneline; git ls-remote --heads --tags origin
MSG
