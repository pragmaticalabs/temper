#!/usr/bin/env bash
# Prints two lines for the change <base>...<head> (default HEAD): `code=true|false` (does it touch code?) and `readers=` (which tests must
# still run). Used by CI's `scope` job: the heavy tier (C-HEAVY-REQ) and ci-ok's Maven jobs (O-1221-PROC item 3) skip their steps on a
# change that cannot affect a test. NOT code: anything under docs/, any *.md, ops/v2/provision/terms/*.toml. Everything else is code (Java,
# poms, scripts, workflows, resources). An empty diff is not code.
# readers=ALL when code changed. Otherwise the test classes v2/ci/not-code-readers.txt (beside this script) names for a changed file, sorted,
# once each, comma-joined, or NONE: a test whose input changed still runs. Never filters by trigger paths: every job runs and reports.
# Usage: touches-code.sh <base-ref> [head-ref]
set -euo pipefail
base=${1:?base ref}; head=${2:-HEAD}
registry="$(cd "$(dirname "$0")" && pwd)/not-code-readers.txt"
[ -f "$registry" ] || { echo "touches-code.sh: no $registry" >&2; exit 2; }
files=$(git diff --name-only "$base...$head")
readers=""
while IFS= read -r f; do
    [ -n "$f" ] || continue
    case "$f" in
        docs/*|*.md|ops/v2/provision/terms/*.toml) ;;
        *) echo "code=true"; echo "readers=ALL"; exit 0 ;;
    esac
    while read -r glob class _; do
        case "$glob" in ''|'#'*|-) continue ;; esac
        # shellcheck disable=SC2254 # the glob is the registry's pattern
        case "$f" in $glob) readers+="$class"$'\n' ;; esac
    done < "$registry"
done <<< "$files"
readers=$(printf '%s' "$readers" | grep -v '^$' | LC_ALL=C sort -u | paste -sd, - || true)
echo "code=false"
echo "readers=${readers:-NONE}"
