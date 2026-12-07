package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;


/// I11, the preflight: P1 the packages, P2 the AppArmor rootlesskit profile, P3 exactly one subuid and one subgid line, P4 uid temper is the provisioner's, P5 uid temper
/// holds no docker group. Each failure input is a refusal with the root byte-identical.
class SeedHostPreflightTest {
    @TempDir
    Path work;

    SeedHostFixture fx;

    @BeforeEach
    void setUp() throws Exception {
        fx = new SeedHostFixture(work);
    }

    @AfterEach
    void tearDown() throws Exception {
        fx.relax();
    }

    static Stream<Arguments> failures() {
        var base = "root:x:0:0:root:/root:/bin/bash\n";
        var two = "temper:100000:65536\ntemper:200000:65536\n";

        return Stream.of(Arguments.of("P1 uidmap missing", "var/lib/fake-dpkg", "slirp4netns\npasst\n"),
                         Arguments.of("P1 slirp4netns missing", "var/lib/fake-dpkg", "uidmap\npasst\n"),
                         Arguments.of("P1 passt missing", "var/lib/fake-dpkg", "uidmap\nslirp4netns\n"),
                         Arguments.of("P2 no rootlesskit profile", "sys/kernel/security/apparmor/profiles", "docker-default (enforce)\n"),
                         Arguments.of("P3 no subuid line", "etc/subuid", "other:100000:65536\n"),
                         Arguments.of("P3 two subuid lines", "etc/subuid", two),
                         Arguments.of("P3 no subgid line", "etc/subgid", ""),
                         Arguments.of("P3 two subgid lines", "etc/subgid", two),
                         Arguments.of("P4 temper is no provisioner uid", "etc/temper/provisioned", "temper 4242\n"),
                         Arguments.of("P4 provisioned record is empty", "etc/temper/provisioned", ""),
                         Arguments.of("P4 no passwd entry", "etc/passwd", base),
                         Arguments.of("P5 temper is a member of docker", "etc/group", "root:x:0:\ntemper:x:1001:\ndocker:x:999:temper\n"),
                         Arguments.of("P5 docker is temper's primary gid", "etc/group", "root:x:0:\ntemper:x:1001:\ndocker:x:1001:\n"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("failures")
    void aFailedPrerequisiteIsRefusedBeforeAnyWrite(String name, String path, String content) throws Exception {
        fx.plant(path, content);
        fx.tighten();

        var before = fx.snapshot();

        fx.assertRefused(fx.apply(), before);
    }

    @Test
    void anotherMemberOfTheDockerGroupIsNotTemper() throws Exception {
        fx.plant("etc/group", "root:x:0:\ntemper:x:1001:\ndocker:x:999:alice,bob\n");

        assertThat(fx.apply().rc()).isZero();
    }
}
