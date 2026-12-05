#!/usr/bin/env bash
# terra-build.sh <pin file> <output dir>: builds the frozen Terra from source into <output dir> as a maven repository.
# Used by CI (v2 job) and by the host freeze, so both stand on one pin (CTO ruling C-CI-TERRA, 2026-12-04). The RC is not
# published anywhere; the claim is SAME SOURCE (the pinned pragmatica commit), not same bytes: the pinned pom has no
# project.build.outputTimestamp, so two builds of the pin differ in jar bytes (reproducible re-freeze R1 is deferred).
#   1. fetch the pinned ref (the archive tag) of the pragmatica repo, require the pin to be on it, require a clean tree, check out the pin;
#   2. assert git rev-parse HEAD equals the pin (check-terra-pin.sh) BEFORE any build; any failure exits non-zero, mvn never runs;
#   3. mvn install -DskipTests of the modules temperd needs into a scratch repo; copy the org/pragmatica-lite/**/<version> dirs;
#   4. write <output dir>/SHA256SUMS (jars, repo-relative paths, LC_ALL=C sorted: the format check-pragmatica-jars.sh reads)
#      and <output dir>/SOURCE-SHA. Third-party jars are not copied: maven resolves those from the normal repositories.
# Environment: TERRA_REPO (default the public pragmatica repo), TERRA_REF (the full ref that holds the pin, default the archive tag
# refs/tags/archive/temper-v2-terra-96f7df9ae661, which keeps the pin reachable after the branch fix/3413-int4 is deleted), TERRA_WORK (checkout dir, default <output dir>.src),
# MVN (default mvn), TERRA_MVN_ARGS (extra maven args, e.g. -Dmaven.repo.local.tail=<seed> on a host), TERRA_KEEP_M2=1.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
pinfile=${1:?usage: terra-build.sh <pin file> <output dir>}; out=${2:?usage: terra-build.sh <pin file> <output dir>}
case $pinfile in /*) ;; *) pinfile=$PWD/$pinfile ;; esac; case $out in /*) ;; *) out=$PWD/$out ;; esac
repo=${TERRA_REPO:-https://github.com/pragmaticalabs/pragmatica.git}; ref=${TERRA_REF:-refs/tags/archive/temper-v2-terra-96f7df9ae661}
work=${TERRA_WORK:-$out.src}; m2=$out.m2; tmpout=$out.tmp
# The modules temperd resolves, with -am (lane-s3-a: 62 modules, 63 version dirs).
PL=terra/launcher,terra/maven-plugin,terra/runtime,terra/http,terra/management,jbct/slice-processor,jbct/jbct-async-check,aether/slice-annotations,aether/http-routing-adapter,aether/resource/interceptors,aether/resource/db-jdbc,aether/resource/db-async,test-logging
die() { echo "terra-build: $*" >&2; exit 1; }
sums() { if command -v sha256sum > /dev/null; then sha256sum "$@"; else shasum -a 256 "$@" | sed 's/ \*/  /'; fi; }

pin=$(head -n 1 "$pinfile" | tr -d '[:space:]')
case $pin in *[!0-9a-f]*|'') die "the pin is not a lowercase hex sha: '$pin'" ;; esac
[ "${#pin}" -eq 40 ] || die "the pin must be the full 40-hex sha, got '$pin'"
[ ! -e "$out" ] || [ -s "$out/SOURCE-SHA" ] || [ -z "$(ls -A "$out")" ] || die "$out exists and is not a terra-build.sh repo dir"

[ -e "$work/.git" ] || { mkdir -p "$work"; git -C "$work" init -q; }
git -C "$work" fetch -q "$repo" "+$ref:refs/terra/pinned" || die "cannot fetch $ref from $repo"
git -C "$work" cat-file -e "$pin^{commit}" 2> /dev/null || die "the pin $pin is not in the fetched history of $ref"
git -C "$work" merge-base --is-ancestor "$pin" refs/terra/pinned || die "the pin $pin is not on $ref"
[ -z "$(git -C "$work" status --porcelain)" ] || die "the checkout $work has local changes: same source is not claimable"
git -C "$work" checkout -q --detach "$pin"
"$here/check-terra-pin.sh" "$pinfile" "$work" || die "refusing to build: the checkout is not at the pin"

rm -rf "$m2" "$tmpout"; mkdir -p "$tmpout"
ver=$(grep -m1 '<version>' "$work/pom.xml" | sed 's:.*<version>\(.*\)</version>.*:\1:')
[ -n "$ver" ] || die "no <version> in $work/pom.xml"
echo "terra-build: building $pin ($ver) modules $PL"
# shellcheck disable=SC2086
(cd "$work" && "${MVN:-mvn}" -B -ntp install -DskipTests -Dmaven.repo.local="$m2" -pl "$PL" -am ${TERRA_MVN_ARGS:-}) || die "maven build failed"
(cd "$m2" && find org/pragmatica-lite -type d -name "$ver" -prune -print | tar -cf - -T -) | tar -xf - -C "$tmpout"
(cd "$tmpout" && find org -type f -name '*.jar' | LC_ALL=C sort | while IFS= read -r f; do sums "$f"; done > SHA256SUMS)
[ -s "$tmpout/SHA256SUMS" ] || die "the build produced no org/pragmatica-lite jar at version $ver"
printf '%s\n' "$pin" > "$tmpout/SOURCE-SHA"
rm -rf "$out"; mv "$tmpout" "$out"; [ -n "${TERRA_KEEP_M2:-}" ] || rm -rf "$m2"
echo "terra-build: $(wc -l < "$out/SHA256SUMS" | tr -d ' ') jars in $out (same source as $pin)"
