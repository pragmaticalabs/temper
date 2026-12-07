#!/bin/sh
# release-sha256.sh <target dir> <out dir>  (INSTALL C1; the temperd pom runs it in the verify phase, after the frozen-jar assertion)
# The build-side release file over the terra archive: copies the ONE `*-terra.zip` of <target dir> to <out dir>/temperd-terra.zip and writes
# <out dir>/RELEASE-<TIP>.sha256 holding `<sha256>  temperd-terra.zip` (the form `sha256sum -c` reads, and the line `temper-install controller` checks).
# TIP is the commit of the checkout this script lives in. Fail closed: no commit, a tree whose tracked files differ from it, no archive or more than one archive writes nothing.
# No 40-hex check on TIP: it is `git rev-parse HEAD`, and temper-install's --tip refuses any other shape when the file is used.
set -eu
[ $# -eq 2 ] || { echo "usage: release-sha256.sh <target dir> <out dir>" >&2; exit 2; }
target=$1; out=$2
here=$(cd "$(dirname "$0")" && pwd)
tip=$(git -C "$here" rev-parse HEAD) || { echo "release-sha256: $here is not a git checkout with a commit" >&2; exit 1; }
dirty=$(git -C "$here" status --porcelain --untracked-files=no) || { echo "release-sha256: cannot read the status of $here" >&2; exit 1; }
[ -z "$dirty" ] || { echo "release-sha256: tracked files differ from commit $tip (the release file would label bytes it does not hold):" >&2; echo "$dirty" | head -5 >&2; exit 1; }
n=0; zip=
for f in "$target"/*-terra.zip; do
  [ -f "$f" ] || continue
  n=$((n + 1)); zip=$f
done
[ "$n" -eq 1 ] || { echo "release-sha256: expected exactly one *-terra.zip in $target, found $n" >&2; exit 1; }
mkdir -p "$out"
cp "$zip" "$out/temperd-terra.zip"
if command -v sha256sum >/dev/null 2>&1; then sum=$(sha256sum "$out/temperd-terra.zip"); else sum=$(shasum -a 256 "$out/temperd-terra.zip"); fi
printf '%s  temperd-terra.zip\n' "${sum%% *}" > "$out/RELEASE-$tip.sha256"
echo "release-sha256: $out/RELEASE-$tip.sha256 ${sum%% *}"
