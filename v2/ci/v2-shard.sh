#!/usr/bin/env bash
# Places every v2 test class outside ops-tests (every *Test.java under v2/<module>/src/test/java) in exactly one of <n> parts, and prints for part <k>
# the surefire excludes file: the classes of the OTHER parts, one path per line, and surefire's own default `**/*$*` (a given excludes file replaces it).
# Excludes, not -Dtest: they add to the excludes and includes in the poms (the built-jar tests), which -Dtest overrides. It also fails toward running: a
# class this script does not see runs in every part, never in none, and the `v2` job in ci.yml fails on a class that ran twice or not at all.
# Deterministic: weighed by v2/ci/v2-shard-times.txt (a class not listed weighs 1 s), heaviest first (ties by name), each on the lightest part so far
# (ties to the lowest index). Part 1 starts with 60 s: it alone runs the format check.
# Usage: v2-shard.sh <k> <n>   |   v2-shard.sh all <n>  (one line per class: "<part> <seconds> <class>", for a balance check)   |   v2-shard.sh classes
set -euo pipefail
k=${1:?part index, all or classes}
root=$(cd "$(dirname "$0")/.." && pwd)
classes=$(find "$root" -path '*/src/test/java/*Test.java' -not -path "$root/ops-tests/*" -type f | sed 's|.*/src/test/java/||; s|\.java$||; s|/|.|g' | LC_ALL=C sort)
[ "$k" != classes ] || { printf '%s\n' "$classes"; exit 0; }
n=${2:?part count}
[[ "$n" =~ ^[1-9][0-9]*$ ]] || { echo "v2-shard.sh: the part count is a positive number, not '$n'" >&2; exit 2; }
[ "$k" = all ] || { [[ "$k" =~ ^[1-9][0-9]*$ ]] && [ "$k" -le "$n" ]; } || { echo "v2-shard.sh: no part '$k' of $n" >&2; exit 2; }
placed=$(printf '%s\n' "$classes" |
    awk -v times="$root/ci/v2-shard-times.txt" '
        BEGIN { while ((getline line < times) > 0) { if (line ~ /^#/ || line == "") continue; split(line, f, " "); w[f[2]] = f[1] } }
        NF { print (($0 in w) ? w[$0] + 0 : 1), $0 }' |
    LC_ALL=C sort -k1,1nr -k2,2 |
    awk -v n="$n" '
        BEGIN { for (b = 1; b <= n; b++) load[b] = 0; load[1] = 60 }
        { best = 1; for (b = 2; b <= n; b++) if (load[b] < load[best]) best = b; load[best] += $1; print best, $1, $2 }')
if [ "$k" = all ]; then printf '%s\n' "$placed"; exit 0; fi
echo '**/*$*'
printf '%s\n' "$placed" | awk -v k="$k" '$1 != k { gsub(/\./, "/", $3); print $3 ".java" }'
