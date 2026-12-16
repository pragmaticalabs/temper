package org.pragmatica.temper.v2.ops.release;

import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// release-remote's own guards (C-RELEASE-R1 (b), (c); #301 B2, B3): each attack is one the gate side cannot make (temper-release always bundles
/// SHA, and a fake build that behaves never trips them), so each is driven here by a shipment at another commit or by a fake-mvn mode. Every
/// refusal names its guard (ReleaseMutantTest disables each guard and shows the message gone) and publishes nothing.
class ReleaseRemoteTest {
    @TempDir
    Path work;

    ReleaseFixture f;

    @BeforeEach
    void fixture() throws Exception {
        f = new ReleaseFixture(work);
        f.greenAtSha();
    }

    static ReleaseFixture.Out attack(ReleaseFixture f, String guard) throws Exception {
        return switch (guard) {
            case "head-clone" -> f.remoteDirect(f.moveTip());
            case "tip" -> {
                f.tip(ReleaseFixture.OTHER);
                yield f.releaseSha();
            }
            case "terra-names" -> {
                java.nio.file.Files.writeString(f.terraTail().resolve("org/pragmatica-lite/core/1.0/core-1.0.jar+bad"), "x\n");
                yield f.releaseSha();
            }
            default -> {
                f.mvnMode = MODES.get(guard);
                yield f.releaseSha();
            }
        };
    }

    /// The fake-build mode that attacks each build-side guard.
    static final java.util.Map<String, String> MODES = java.util.Map.of("head-build", "move-head",
                                                                       "tracked", "touch-tracked",
                                                                       "one-release", "two-releases",
                                                                       "version-timeout", "slow-jar",
                                                                       "zip-test", "zip-crc",
                                                                       "zip-entries", "zip-missing",
                                                                       "zip-sums", "zip-sums",
                                                                       "zip-stamp", "zip-stamp");

    /// The words each guard's refusal says.
    static final java.util.Map<String, String> SAYS = java.util.Map.ofEntries(java.util.Map.entry("tip", "is not main's TIP"),
                                                                             java.util.Map.entry("head-clone", "the checkout's HEAD is"),
                                                                             java.util.Map.entry("head-build", "HEAD moved during the build"),
                                                                             java.util.Map.entry("tracked", "the build changed tracked files"),
                                                                             java.util.Map.entry("one-release", "not exactly RELEASE-"),
                                                                             java.util.Map.entry("version-timeout", "did not answer --version within"),
                                                                             java.util.Map.entry("zip-test", "fails unzip -t"),
                                                                             java.util.Map.entry("zip-entries", "temperd-terra.zip lacks"),
                                                                             java.util.Map.entry("zip-sums", "SHA256SUMS of temperd-terra.zip"),
                                                                             java.util.Map.entry("zip-stamp", "temperd jar in temperd-terra.zip says version"),
                                                                             java.util.Map.entry("terra-names", "the terra tar would hold a member named"));

    private void refusedBy(String guard) throws Exception {
        var r = attack(f, guard);

        assertThat(r.rc()).as("<<%s refuses>> %s", guard, r.out()).isEqualTo(3);
        assertThat(r.out()).contains(SAYS.get(guard));
        assertThat(f.published()).as("<<nothing published>>").isEmpty();
    }

    @Test
    void aShipmentWhoseBundleIsAtAnotherCommitIsRefusedAtTheClone() throws Exception {
        refusedBy("head-clone");
        assertThat(f.traceText()).as("<<refused before the build>>").doesNotContain("mvn ");
    }

    @Test
    void aBuildThatMovesHeadIsRefused() throws Exception {
        refusedBy("head-build");
    }

    @Test
    void aBuildThatEditsATrackedFileIsRefused() throws Exception {
        refusedBy("tracked");
    }

    @Test
    void aSecondReleaseFileBesideTheRightOneIsRefused() throws Exception {
        refusedBy("one-release");
    }

    @Test
    void anAgentJarThatDoesNotAnswerVersionInTimeIsRefused() throws Exception {
        refusedBy("version-timeout");
    }

    @Test
    void aTerraZipWithABadCrcIsRefused_thePositiveControlOfTheZipSmoke() throws Exception {
        refusedBy("zip-test");
    }

    @Test
    void aTerraZipLackingAnExpectedEntryIsRefused() throws Exception {
        refusedBy("zip-entries");
    }

    @Test
    void aTerraZipWhoseSumsDisagreeWithItsJarsIsRefused() throws Exception {
        refusedBy("zip-sums");
    }

    @Test
    void aTerraZipWhoseTemperdJarIsStampedWithAnotherShaIsRefused() throws Exception {
        var r = attack(f, "zip-stamp");

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains(SAYS.get("zip-stamp")).contains("2222222222222222222222222222222222222222");
        assertThat(f.published()).isEmpty();
    }

    @Test
    void theRecordCarriesTheZipSmoke() throws Exception {
        var r = f.releaseSha();

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(java.nio.file.Files.readString(f.released(f.sha).resolve("RELEASE-RECORD"))).contains("smoke zip temperd-terra.zip unzip -t ok")
                                                                                                .contains("smoke zip temperd jar version " + f.sha);
    }

    private static String sha256(java.nio.file.Path file) throws Exception {
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(java.nio.file.Files.readAllBytes(file)));
    }

    private static String terraName(ReleaseFixture f) throws Exception {
        return "terra-" + java.nio.file.Files.readString(f.terraTail().resolve("SOURCE-SHA")).trim().substring(0, 12) + ".tar";
    }

    @Test
    void theReleaseCarriesTheTerraTarAndItsSha256IsInTheRecord() throws Exception {
        var r = f.releaseSha();
        var name = terraName(f);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(java.nio.file.Files.exists(f.released(f.sha).resolve(name))).isTrue();
        assertThat(java.nio.file.Files.readString(f.released(f.sha).resolve("RELEASE-RECORD"))).contains("artifact " + sha256(f.released(f.sha).resolve(name)) + "  " + name)
                                                                                                .contains("smoke terra " + name + " 1 jars match SHA256SUMS");
    }

    @Test
    void twoReleasesAtTheSamePinCarryTheSameTerraSha256() throws Exception {
        var first = f.releaseSha();
        var name = terraName(f);

        assertThat(first.rc()).as(first.out()).isZero();

        var second = f.releaseNext(8);

        assertThat(second.rc()).as(second.out()).isZero();
        assertThat(sha256(f.released(f.lastSha).resolve(name))).as("<<every host keeps identical bytes across releases>>").isEqualTo(sha256(f.released(f.sha).resolve(name)));
        assertThat(java.nio.file.Files.readString(f.released(f.lastSha).resolve("RELEASE-RECORD"))).contains("(reused from " + f.sha + ")");
    }

    @Test
    void aPreviousTarWhoseBytesNoLongerMatchItsRecordIsNotReused() throws Exception {
        assertThat(f.releaseSha().rc()).isZero();

        var name = terraName(f);

        java.nio.file.Files.writeString(f.released(f.sha).resolve(name), "altered", java.nio.file.StandardOpenOption.APPEND);

        var second = f.releaseNext(8);

        assertThat(second.rc()).as(second.out()).isZero();
        assertThat(java.nio.file.Files.readString(f.released(f.lastSha).resolve("RELEASE-RECORD"))).contains("(made from ").doesNotContain("reused from");
        assertThat(sha256(f.released(f.lastSha).resolve(name))).isNotEqualTo(sha256(f.released(f.sha).resolve(name)));
    }

    @Test
    void aFrozenTerraWithAnAlteredJarIsRefusedAndNothingIsPublished() throws Exception {
        java.nio.file.Files.writeString(f.terraTail().resolve("org/pragmatica-lite/core/1.0/core-1.0.jar"), "ALTERED\n");

        var r = f.releaseSha();

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("does not match SHA256SUMS");
        assertThat(f.published()).isEmpty();
    }

    /// #383 gap 3: the release packs the tar under the SAME rule install-terra applies (terra_part_ok, imported from the checkout's root-io), so a bad name fails the release, naming the member.
    @Test
    void aFrozenTerraHoldingANameInstallTerraRefusesFailsTheReleaseNamingTheMember() throws Exception {
        var r = attack(f, "terra-names");

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains(SAYS.get("terra-names")).contains("org/pragmatica-lite/core/1.0/core-1.0.jar+bad");
        assertThat(f.published()).isEmpty();
    }

    @Test
    void aFrozenTerraAtAnotherPinIsRefused() throws Exception {
        java.nio.file.Files.writeString(f.terraTail().resolve("SOURCE-SHA"), "1".repeat(40) + "\n");

        var r = f.releaseSha();

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("SOURCE-SHA is not the pin");
        assertThat(f.published()).isEmpty();
    }

    private static void removeTree(java.nio.file.Path root) throws Exception {
        try (var all = java.nio.file.Files.walk(root)) {
            for (var p : all.sorted(java.util.Comparator.reverseOrder()).toList()) {
                java.nio.file.Files.delete(p);
            }
        }
    }

    @Test
    void aHostWithNoFrozenTerraForThePinBuildsItWithTerraBuildAndPublishesItsTar() throws Exception {
        removeTree(f.terraTail());

        var r = f.releaseSha();

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(f.traceText()).contains("terra-build ").contains("/v2/ci/terra-pin ");
        assertThat(java.nio.file.Files.exists(f.released(f.sha).resolve(terraName(f)))).isTrue();
        assertThat(java.nio.file.Files.readString(f.released(f.sha).resolve("RELEASE-RECORD"))).contains("(made from ");
    }

    @Test
    void aTerraBuildThatFailsRefusesTheReleaseLoudlyAndLeavesNoTailBehind() throws Exception {
        removeTree(f.terraTail());
        java.nio.file.Files.writeString(f.remote.resolve("terra-build.fail"), "x");

        var r = f.releaseSha();

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("terra-build.sh failed for the pin");
        assertThat(f.published()).isEmpty();
        assertThat(java.nio.file.Files.exists(f.terraTail())).isFalse();
    }
}
