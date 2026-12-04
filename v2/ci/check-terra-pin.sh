#!/usr/bin/env bash
# check-terra-pin.sh <pin file> <dir>: the enforcer of the "same source" claim (CTO ruling C-CI-TERRA). Exits non-zero unless the
# Terra sources behind <dir> are at exactly the commit the pin file names. <dir> is either the git checkout (git rev-parse HEAD)
# or the repo dir terra-build.sh produced (its SOURCE-SHA, written from that checkout's HEAD at build time; a cache hit has no checkout).
# The pin must be a full 40-hex sha: an abbreviation is refused, not resolved.
set -euo pipefail
pinfile=${1:?usage: check-terra-pin.sh <pin file> <dir>}; dir=${2:?usage: check-terra-pin.sh <pin file> <dir>}
[ -f "$pinfile" ] || { echo "check-terra-pin: no pin file $pinfile" >&2; exit 1; }
pin=$(head -n 1 "$pinfile" | tr -d '[:space:]')
case $pin in *[!0-9a-f]*|'') echo "check-terra-pin: the pin is not a lowercase hex sha: '$pin'" >&2; exit 1 ;; esac
[ "${#pin}" -eq 40 ] || { echo "check-terra-pin: the pin must be the full 40-hex sha, got '$pin'" >&2; exit 1; }
if [ -e "$dir/.git" ]; then have=$(git -C "$dir" rev-parse HEAD)
elif [ -s "$dir/SOURCE-SHA" ]; then have=$(head -n 1 "$dir/SOURCE-SHA" | tr -d '[:space:]')
else echo "check-terra-pin: $dir is neither a git checkout nor a terra-build.sh repo dir (no SOURCE-SHA)" >&2; exit 1; fi
[ "$have" = "$pin" ] || { echo "check-terra-pin: Terra sources at $have, the pin names $pin" >&2; exit 1; }
echo "check-terra-pin: Terra sources at the pin $pin"
