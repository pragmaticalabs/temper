#!/usr/bin/env bash
# Prints `code=true` or `code=false` for the change <base>...<head> (default HEAD). Used by CI's `scope` job: the other jobs skip their steps on a change
# that cannot affect a test. NOT code: anything under docs/, any *.md. Everything else is code. An empty diff is not code.
# Usage: touches-code.sh <base-ref> [head-ref]
set -euo pipefail
base=${1:?base ref}; head=${2:-HEAD}
files=$(git diff --name-only "$base...$head")
while IFS= read -r f; do
    case "$f" in
        ''|docs/*|*.md) ;;
        *) echo "code=true"; exit 0 ;;
    esac
done <<< "$files"
echo "code=false"
