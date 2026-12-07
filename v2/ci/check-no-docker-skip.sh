#!/usr/bin/env bash
# C-CI-V1-FROZEN-G2-AMEND (CTO, 2026-12-07): the v1 Docker canary is gone, so a v2 test must never be able to SKIP for want of Docker:
# a missing Docker has to FAIL the Testcontainers tests, not pass them by silence. This guard fails when a v2 test source (Java under
# <root>/*/src/test and <root>/*/*/src/test) holds, case-insensitively, any of:
#   1. `disabledWithoutDocker`                       (@Testcontainers(disabledWithoutDocker = true): skips when Docker is missing)
#   2. `DockerClientFactory`                          (the only API that asks whether Docker is available; a guard built on it is an availability check)
#   3. an assumption call  assume*( ... )  or  Assumptions.abort( ... )  whose statement (up to the next `;`) names docker
#   4. an @EnabledIf* / @DisabledIf* annotation whose argument list (up to the closing `)`) names docker
# Usage: check-no-docker-skip.sh [root, default: the directory of this script's parent, i.e. v2]. Exit 1 on any hit, 0 when clean.
set -u
root=${1:-$(cd "$(dirname "$0")/.." && pwd)}
hits=$(find "$root" -path '*/src/test/*' -name '*.java' -type f -print0 | xargs -0 perl -0777 -ne '
    my $f = $ARGV; my $s = $_;
    while ($s =~ /(disabledWithoutDocker)/gi)                                         { print "$f: $1\n" }
    while ($s =~ /(DockerClientFactory)/gi)                                            { print "$f: $1\n" }
    while ($s =~ /\b((?:Assumptions\s*\.\s*)?(?:assume\w*|abort)\s*\([^;]*?docker[^;]*)/gi) { my $m = $1; $m =~ s/\s+/ /g; print "$f: assumption on docker: ", substr($m, 0, 80), "\n" }
    while ($s =~ /(\@(?:Enabled|Disabled)If\w*\s*\([^)]*?docker[^)]*)/gi)             { my $m = $1; $m =~ s/\s+/ /g; print "$f: condition on docker: ", substr($m, 0, 80), "\n" }
    close ARGV if eof;')
if [ -n "$hits" ]; then
    echo "$hits" >&2
    echo "FAIL: a v2 test can skip for want of Docker (no Docker canary in CI any more); a missing Docker must fail the test" >&2
    exit 1
fi
echo "no v2 test source skips or assumes on Docker"
