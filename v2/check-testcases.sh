#!/usr/bin/env bash
# Fails when the surefire reports under <root>/*/target/surefire-reports hold zero <testcase> elements: a suite that
# ran nothing (tests excluded, a module skipped, a renamed pattern) must not read as green. Counts every module, so a new
# module is included without editing this file. Usage: check-testcases.sh [root, default: the directory of this script].
set -u
root=${1:-$(cd "$(dirname "$0")" && pwd)}
total=0
while IFS= read -r f; do
    n=$(grep -o '<testcase[ >]' "$f" | wc -l)
    total=$((total + n))
done < <(find "$root" -path '*/target/surefire-reports/TEST-*.xml' -type f)
echo "v2 surefire testcases: $total"
if [ "$total" -le 0 ]; then
    echo "FAIL: the v2 run produced zero <testcase> elements (floor is 1)" >&2
    exit 1
fi
