#!/usr/bin/env bash
# Pins terra-build.sh and check-terra-pin.sh against a fixture upstream (no network, no maven: a fake mvn on PATH records
# that it was called). Green: the pinned commit builds and its repo dir carries SHA256SUMS in the check-pragmatica-jars.sh
# format. Red, and the build never started: a pin that names an unknown commit, an abbreviated sha, a commit that is not on
# the pinned ref, a pinned ref that cannot be fetched, or a dirty checkout; and the sha enforcer alone refuses a checkout at another sha than the pin.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_SYSTEM=/dev/null GIT_AUTHOR_NAME=t GIT_AUTHOR_EMAIL=t@t GIT_COMMITTER_NAME=t GIT_COMMITTER_EMAIL=t@t

up=$tmp/up; git init -q -b pinned "$up"
printf '<project>\n<version>9.9.9-rcT</version>\n</project>\n' > "$up/pom.xml"; git -C "$up" add pom.xml; git -C "$up" commit -qm one
c1=$(git -C "$up" rev-parse HEAD)
echo two > "$up/f"; git -C "$up" add f; git -C "$up" commit -qm two; c2=$(git -C "$up" rev-parse HEAD)
git -C "$up" checkout -q -b other "$c1"; echo x > "$up/g"; git -C "$up" add g; git -C "$up" commit -qm off-branch; off=$(git -C "$up" rev-parse HEAD)

mkdir "$tmp/bin"; cat > "$tmp/bin/mvn" <<'MVN'
#!/bin/sh
echo "$*" >> "$MVN_MARK"
for a in "$@"; do case $a in -Dmaven.repo.local=*) r=${a#*=} ;; esac; done
d=$r/org/pragmatica-lite/core/9.9.9-rcT; mkdir -p "$d" "$r/org/pragmatica-lite/core/0.0.1" "$r/org/other"
echo jar > "$d/core-9.9.9-rcT.jar"; echo jar > "$d/core-9.9.9-rcT-sources.jar"; echo old > "$r/org/pragmatica-lite/core/0.0.1/core-0.0.1.jar"
echo third > "$r/org/other/x.jar"
MVN
chmod +x "$tmp/bin/mvn"
git -C "$up" tag pinned-tag "$c2"   # the ref the pin rides on is a tag, as in production; c2 is its tip, c1 is in its history
export PATH=$tmp/bin:$PATH MVN=$tmp/bin/mvn TERRA_MVN_ARGS= MVN_MARK=$tmp/mvn.calls TERRA_REPO=$up TERRA_REF=refs/tags/pinned-tag

refused() {  # refused <name> <pin sha> [prepare-cmd]: terra-build.sh must exit non-zero and never call mvn
    local n=$1 pin=$2; : > "$MVN_MARK"; rm -rf "$tmp/o-$n" "$tmp/o-$n.src"
    printf '%s\n' "$pin" > "$tmp/pin-$n"
    [ -z "${3:-}" ] || eval "$3"
    if "$here/terra-build.sh" "$tmp/pin-$n" "$tmp/o-$n" > "$tmp/out-$n" 2>&1; then echo "FAIL: $n must be refused"; cat "$tmp/out-$n"; exit 1; fi
    [ ! -s "$MVN_MARK" ] || { echo "FAIL: $n reached the build: $(cat "$MVN_MARK")"; exit 1; }
}
refused unknown 0123456789abcdef0123456789abcdef01234567
refused abbreviated "${c1:0:12}"
refused off-branch "$off" "git init -q $tmp/o-off-branch.src && git -C $tmp/o-off-branch.src fetch -q $up other:refs/heads/other"
refused empty ""
refused missing-ref "$c1" "export TERRA_REF=refs/tags/no-such-tag"; TERRA_REF=refs/tags/pinned-tag
grep -q "cannot fetch refs/tags/no-such-tag" "$tmp/out-missing-ref" || { echo "FAIL: a ref that cannot be fetched must die at the fetch"; cat "$tmp/out-missing-ref"; exit 1; }
refused dirty "$c1" "git clone -q $up $tmp/o-dirty.src && git -C $tmp/o-dirty.src checkout -q $c1 && echo dirt >> $tmp/o-dirty.src/pom.xml"

: > "$MVN_MARK"; printf '%s\n' "$c1" > "$tmp/pin-ok"
"$here/terra-build.sh" "$tmp/pin-ok" "$tmp/o-ok" > "$tmp/out-ok" 2>&1 || { echo "FAIL: the pinned commit must build"; cat "$tmp/out-ok"; exit 1; }
[ "$(wc -l < "$MVN_MARK")" -eq 1 ] || { echo "FAIL: mvn must run once"; exit 1; }
grep -q -- '-DskipTests' "$MVN_MARK" || { echo "FAIL: tests must be skipped"; exit 1; }
[ "$(cat "$tmp/o-ok/SOURCE-SHA")" = "$c1" ] || { echo "FAIL: SOURCE-SHA must name the pin"; exit 1; }
[ -f "$tmp/o-ok/org/pragmatica-lite/core/9.9.9-rcT/core-9.9.9-rcT.jar" ] || { echo "FAIL: the built version dir must be in the repo dir"; exit 1; }
[ ! -e "$tmp/o-ok/org/pragmatica-lite/core/0.0.1" ] && [ ! -e "$tmp/o-ok/org/other" ] || { echo "FAIL: only the pinned version of org/pragmatica-lite may be copied"; exit 1; }
j=org/pragmatica-lite/core/9.9.9-rcT
want=$(printf '%s  %s\n%s  %s\n' "$(sha256sum < "$tmp/o-ok/$j/core-9.9.9-rcT-sources.jar" | cut -d' ' -f1)" "$j/core-9.9.9-rcT-sources.jar" \
    "$(sha256sum < "$tmp/o-ok/$j/core-9.9.9-rcT.jar" | cut -d' ' -f1)" "$j/core-9.9.9-rcT.jar")
[ "$(cat "$tmp/o-ok/SHA256SUMS")" = "$want" ] || { echo "FAIL: SHA256SUMS format/content"; cat "$tmp/o-ok/SHA256SUMS"; exit 1; }
"$here/check-terra-pin.sh" "$tmp/pin-ok" "$tmp/o-ok" > /dev/null || { echo "FAIL: the enforcer must accept the repo dir at the pin"; exit 1; }
"$here/check-terra-pin.sh" "$tmp/pin-ok" "$tmp/o-ok.src" > /dev/null || { echo "FAIL: the enforcer must accept the checkout at the pin"; exit 1; }

printf '%s\n' "$c2" > "$tmp/pin-c2"
if "$here/check-terra-pin.sh" "$tmp/pin-c2" "$tmp/o-ok" > /dev/null 2>&1; then echo "FAIL: repo dir built at another sha than the pin must be refused"; exit 1; fi
if "$here/check-terra-pin.sh" "$tmp/pin-c2" "$tmp/o-ok.src" > /dev/null 2>&1; then echo "FAIL: checkout at another sha than the pin must be refused"; exit 1; fi
mkdir "$tmp/bare"; if "$here/check-terra-pin.sh" "$tmp/pin-ok" "$tmp/bare" > /dev/null 2>&1; then echo "FAIL: a dir with no recorded sha must be refused"; exit 1; fi
echo "terra build self-test: ok"
