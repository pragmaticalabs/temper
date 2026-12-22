#!/usr/bin/env bash
# Prints the ops-tests classes of shard <k> (1-based) of <n>, as two lines: `test=<surefire classes>` and `it=<failsafe classes>`,
# comma-joined, or NONE. Deterministic: the classes are every *Test.java and *IT.java under v2/ops-tests/src/test/java, weighed by
# v2/ci/ops-shard-times.txt (a class not listed weighs 30 s), and placed greedily, heaviest first (ties by name), each on the
# lightest shard so far (ties to the lowest index). Every class lands in exactly one shard, whatever the times file says.
# Tiers (owner 2026-12-21): `heavy` places only the classes listed in v2/ci/ops-heavy.txt (the pre-merge gate), `fast` (the default)
# places every other class. Per tier every class lands in exactly one shard. A listed class with no test source exits 1, naming it.
# Only (O-1221-PROC item 3): ALL (the default) places the whole tier; NONE places nothing; a comma list (touches-code.sh's readers= on a
# not-code change) places only its members that are in the tier, each in exactly one shard.
# Usage: ops-shard.sh <k> <n> [fast|heavy] [ALL|NONE|<classes>]   |   ops-shard.sh all <n> [fast|heavy] [only]  (one line per shard: "<k> <seconds> <classes>", for a balance check)
set -euo pipefail
k=${1:?shard index or all}; n=${2:?shard count}; tier=${3:-fast}; only=${4:-ALL}
case "$tier" in fast|heavy) ;; *) echo "ops-shard.sh: unknown tier '$tier' (fast or heavy)" >&2; exit 2 ;; esac
root=$(cd "$(dirname "$0")/.." && pwd)
all=$(find "$root/ops-tests/src/test/java" \( -name '*Test.java' -o -name '*IT.java' \) -type f | sed 's|.*/||; s|\.java$||' | LC_ALL=C sort)
heavy=$(grep -v -e '^#' -e '^[[:space:]]*$' "$root/ci/ops-heavy.txt" | LC_ALL=C sort -u || true)
ghost=$(LC_ALL=C comm -13 <(printf '%s\n' "$all") <(printf '%s\n' "$heavy") | grep -v '^$' || true)
[ -z "$ghost" ] || { echo "ops-shard.sh: ops-heavy.txt lists classes with no test source: $(echo $ghost)" >&2; exit 1; }
if [ "$tier" = heavy ]; then sel=$(LC_ALL=C comm -12 <(printf '%s\n' "$all") <(printf '%s\n' "$heavy")); else sel=$(LC_ALL=C comm -23 <(printf '%s\n' "$all") <(printf '%s\n' "$heavy")); fi
case "$only" in
    ALL) ;;
    NONE) sel="" ;;
    *) sel=$(LC_ALL=C comm -12 <(printf '%s\n' "$sel") <(tr ',' '\n' <<< "$only" | LC_ALL=C sort -u)) ;;
esac
printf '%s\n' "$sel" | { grep -v '^$' || true; } |
awk -v k="$k" -v n="$n" -v times="$root/ci/ops-shard-times.txt" '
    BEGIN { while ((getline line < times) > 0) { if (line ~ /^#/ || line == "") continue; split(line, f, " "); w[f[2]] = f[1] } }
    { c[NR] = $0; s[NR] = ($0 in w) ? w[$0] + 0 : 30 }
    END {
        m = NR
        for (i = 1; i <= m; i++) o[i] = i
        for (i = 2; i <= m; i++) { v = o[i]; j = i - 1
            while (j >= 1 && (s[o[j]] < s[v] || (s[o[j]] == s[v] && c[o[j]] > c[v]))) { o[j + 1] = o[j]; j-- }
            o[j + 1] = v }
        for (b = 1; b <= n; b++) load[b] = 0
        for (i = 1; i <= m; i++) { x = o[i]; best = 1
            for (b = 2; b <= n; b++) if (load[b] < load[best]) best = b
            load[best] += s[x]; at[x] = best }
        if (k == "all") { for (b = 1; b <= n; b++) { l = ""; for (i = 1; i <= m; i++) if (at[i] == b) l = l " " c[i]; print b, load[b] l }; exit }
        t = ""; it = ""
        for (i = 1; i <= m; i++) if (at[i] == k) { if (c[i] ~ /IT$/) it = it (it == "" ? "" : ",") c[i]; else t = t (t == "" ? "" : ",") c[i] }
        print "test=" (t == "" ? "NONE" : t); print "it=" (it == "" ? "NONE" : it)
    }'
