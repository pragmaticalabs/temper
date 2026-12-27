package org.pragmatica.temper.v2.ops.release;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// release-build packages exactly the commit it is given, checks the built files (not the sources), and writes the release directory only when every check
/// passed. Each guard has one attack; the same attack on a copy with that guard disabled must no longer be refused with the guard's words, so no guard is
/// one the tests cannot see.
class ReleaseBuildTest {
    @TempDir
    Path work;

    interface Attack {
        void on(ReleaseFixture f) throws Exception;
    }

    record Guard(Attack attack, String says) {}

    static Guard mode(String mvnMode, String says) {
        return new Guard(f -> f.mvnMode = mvnMode, says);
    }

    static final Map<String, Guard> GUARDS = Map.ofEntries(Map.entry("head", new Guard(f -> f.commit("moved"), "the checkout's HEAD is")),
                                                           Map.entry("clean", new Guard(f -> Files.writeString(f.src.resolve("stray"), "x"), "the checkout is not clean")),
                                                           Map.entry("head-build", mode("move-head", "HEAD moved during the build")),
                                                           Map.entry("tracked", mode("touch-tracked", "the build changed tracked files")),
                                                           Map.entry("one-release", mode("two-releases", "not exactly RELEASE-")),
                                                           Map.entry("version-timeout", mode("slow-jar", "did not answer --version within")),
                                                           Map.entry("zip-test", mode("zip-crc", "fails unzip -t")),
                                                           Map.entry("zip-entries", mode("zip-missing", "temperd-terra.zip lacks")),
                                                           Map.entry("zip-sums", mode("zip-sums", "SHA256SUMS of temperd-terra.zip")),
                                                           Map.entry("zip-stamp", mode("zip-stamp", "temperd jar in temperd-terra.zip says version")),
                                                           Map.entry("terra-names", new Guard(f -> Files.writeString(f.terra.resolve(ReleaseFixture.JAR + "+bad"), "x\n"),
                                                                                              "the terra tar would hold a member named")));

    static List<String> guards() {
        return GUARDS.keySet().stream().sorted().toList();
    }

    private ReleaseFixture fixture() throws Exception {
        return new ReleaseFixture(work, "");
    }

    private static void refused(ReleaseFixture f, String says) throws Exception {
        var r = f.build();

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("REFUSE").contains(says);
        assertThat(f.written()).as("<<nothing written>>").isEmpty();
    }

    @Test
    void theCommitIsPackagedCheckedAndWrittenWithItsRecord() throws Exception {
        var f = fixture();
        var r = f.build();

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(f.written()).containsExactlyInAnyOrder("RELEASE-" + f.sha + ".sha256", "RELEASE-RECORD", "agent-" + f.sha + ".tar", "agent-" + f.sha + ".tar.sha256",
                                                          "temperd-terra.zip", f.terraTar, "setup-builder", "setup-controller");

        var record = Files.readString(f.out.resolve("RELEASE-RECORD"));

        for (var name : List.of("agent-" + f.sha + ".tar", "temperd-terra.zip", f.terraTar, "setup-builder", "setup-controller")) {
            assertThat(record).contains("artifact " + ReleaseFixture.sha256(Files.readAllBytes(f.out.resolve(name))) + "  " + name);
        }
        assertThat(record.lines().filter(l -> l.startsWith("sha "))).as("<<the one line seed-host reads the commit from>>").containsExactly("sha " + f.sha);
        assertThat(record).contains("checkout head " + f.sha + " clean")
                          .contains("smoke version " + f.sha)
                          .contains("smoke zip temperd jar version " + f.sha)
                          .contains("smoke terra " + f.terraTar + " 1 jars match SHA256SUMS")
                          .containsPattern("smoke terms derive agent xmx [0-9]+");
        assertThat(f.trace()).contains("clean verify -DskipTests -Dtemper.tip=" + f.sha)
                             .contains("-Dmaven.repo.local.tail=" + f.terra)
                             .contains("mvn-head " + f.sha);
    }

    @ParameterizedTest
    @MethodSource("guards")
    void eachGuardRefusesItsAttackAndWritesNothing(String guard) throws Exception {
        var f = fixture();

        GUARDS.get(guard).attack().on(f);
        refused(f, GUARDS.get(guard).says());
    }

    @ParameterizedTest
    @MethodSource("guards")
    void disablingAGuardSilencesItsRefusal(String guard) throws Exception {
        var f = new ReleaseFixture(work, guard);

        GUARDS.get(guard).attack().on(f);

        var r = f.build();

        assertThat(r.out()).doesNotContain(GUARDS.get(guard).says());
        assertThat(r.rc()).as("<<a release or a later refusal, not a broken script>> %s", r.out()).isIn(0, 3);
    }

    @Test
    void aFailedBuildAndUnusableBuiltFilesAreRefused() throws Exception {
        var f = fixture();

        for (var bad : Map.of("fail", "the package build failed", "other-version", "says version '2222222222222222222222222222222222222222'",
                              "broken-jar", "does not run --version", "broken-terms", "temper-terms failed").entrySet()) {
            f.mvnMode = bad.getKey();
            refused(f, bad.getValue());
        }
    }

    @Test
    void anExistingOutputIsRefusedAndLeftAsItIs() throws Exception {
        var f = fixture();

        Files.createDirectories(f.out);
        Files.writeString(f.out.resolve("RELEASE-RECORD"), "earlier\n");

        assertThat(f.build().rc()).isEqualTo(3);
        assertThat(Files.readString(f.out.resolve("RELEASE-RECORD"))).isEqualTo("earlier\n");
        assertThat(f.trace()).doesNotContain("mvn ");
    }

    @Test
    void aTerraRepositoryWithAnAlteredJarOrAnotherPinIsRefused() throws Exception {
        var f = fixture();

        Files.writeString(f.terra.resolve(ReleaseFixture.JAR), "ALTERED\n");
        refused(f, "does not match SHA256SUMS");
        Files.writeString(f.terra.resolve("SOURCE-SHA"), "1".repeat(40) + "\n");
        refused(f, "SOURCE-SHA is not the pin");
    }
}
