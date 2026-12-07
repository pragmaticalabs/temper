#!/usr/bin/env bash
# Self-test of check-no-docker-skip.sh: it must be green on a clean tree and red on each skip form (a guard that cannot fail proves nothing).
set -u
here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
fail=0
t=$tmp/m/src/test/java/X.java
expect() { # name, expected rc, java body
    mkdir -p "$(dirname "$t")"; rm -f "$tmp"/m/src/test/java/*.java
    printf 'class X {\n%s\n}\n' "$3" > "$t"
    "$here/check-no-docker-skip.sh" "$tmp" > /dev/null 2>&1; rc=$?
    if [ "$rc" = "$2" ]; then echo "ok   $1 (rc=$rc)"; else echo "FAIL $1: rc=$rc, expected $2"; fail=1; fi
}
expect "clean: plain test"                    0 '@Test void a() {}'
expect "clean: unrelated assumption"          0 '@Test void a() { assumeTrue(hour.equals(now), "an hour boundary"); }'
expect "clean: @Testcontainers"               0 '@Testcontainers class Y {}'
expect "red: disabledWithoutDocker"           1 '@Testcontainers(disabledWithoutDocker = true) class Y {}'
expect "red: DockerClientFactory"             1 'boolean b = DockerClientFactory.instance().isDockerAvailable();'
expect "red: assumeTrue on docker"            1 '@Test void a() { assumeTrue(dockerUp(), "x"); }'
expect "red: Assumptions.abort on docker"     1 '@Test void a() { Assumptions.abort("no docker"); }'
expect "red: assumption split over lines"     1 '@Test void a() { Assumptions.assumeTrue(
        probe.dockerReachable()); }'
expect "red: @EnabledIf docker"               1 '@EnabledIf("dockerAvailable") class Y {}'
expect "red: @DisabledIfEnvironmentVariable"  1 '@DisabledIfEnvironmentVariable(named = "NO_DOCKER", matches = ".*", disabledReason = "docker") class Y {}'
exit $fail
