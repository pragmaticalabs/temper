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
                                                                             java.util.Map.entry("zip-stamp", "temperd jar in temperd-terra.zip says version"));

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
}
