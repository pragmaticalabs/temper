#!/usr/bin/env bash
# Prints `code=true` or `code=false`: does the change <base>...<head> (default HEAD) touch code? Used by the heavy tier (C-HEAVY-REQ) to
# short-circuit to green on a change that cannot affect a test. NOT code: anything under docs/, any *.md, ops/v2/provision/terms/*.toml.
# Everything else is code (Java, poms, scripts, workflows, resources). An empty diff is not code. Never filters by trigger paths: the
# heavy jobs always run and report; only their steps are skipped.
# Usage: touches-code.sh <base-ref> [head-ref]
set -euo pipefail
base=${1:?base ref}; head=${2:-HEAD}
files=$(git diff --name-only "$base...$head")
while IFS= read -r f; do
    [ -n "$f" ] || continue
    case "$f" in
        docs/*|*.md|ops/v2/provision/terms/*.toml) ;;
        *) echo "code=true"; exit 0 ;;
    esac
done <<< "$files"
echo "code=false"
