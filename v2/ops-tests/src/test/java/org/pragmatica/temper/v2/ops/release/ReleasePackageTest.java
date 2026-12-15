package org.pragmatica.temper.v2.ops.release;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// C-RELEASE-R1 (b) and (c): past a green gate, temper-release ships a git bundle of exactly SHA to the build host, which packages it in a fresh
/// clone (HEAD == SHA, nothing modified or untracked) with -DskipTests and -Dtemper.tip=SHA, then smokes the built bytes: the bundle's agent.jar
/// answers SHA to `--version`, both .sha256 files check, and the bundle's temper-terms derives the agent's xmx from the release-smoke terms (a
/// non-production target). Only then are the artifacts and the release record moved into work/release/SHA in one rename; any refusal leaves
/// work/release untouched.
class ReleasePackageTest {
    @TempDir
    Path work;

    ReleaseFixture f;

    @BeforeEach
    void fixture() throws Exception {
        f = new ReleaseFixture(work);
        f.greenAtSha();
    }

    private void refusedUnpublished(ReleaseFixture.Out r, String why) throws Exception {
        assertThat(r.rc()).as("<<refused: %s>> %s", why, r.out()).isEqualTo(3);
        assertThat(r.out()).contains("REFUSE");
        assertThat(f.published()).as("<<nothing published>>").isEmpty();
    }

    @Test
    void aGreenShaIsPackagedSmokedAndPublishedWithItsRecord() throws Exception {
        var r = f.releaseSha();

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(f.published()).as("<<the order is not pinned: it depends on whether SHA starts with a digit or a letter>>").containsExactlyInAnyOrder(f.sha,
                                                  f.sha + "/RELEASE-" + f.sha + ".sha256",
                                                  f.sha + "/RELEASE-RECORD",
                                                  f.sha + "/agent-" + f.sha + ".tar",
                                                  f.sha + "/agent-" + f.sha + ".tar.sha256",
                                                  f.sha + "/temperd-terra.zip",
                                                  f.sha + "/terra-" + java.nio.file.Files.readString(f.terraTail().resolve("SOURCE-SHA")).trim().substring(0, 12) + ".tar");

        var record = Files.readString(f.released(f.sha).resolve("RELEASE-RECORD"));

        assertThat(record).contains("sha " + f.sha)
                          .contains("run 7 event push branch main")
                          .contains("job ci-ok success")
                          .contains("job v2-ops (5/5) success")
                          .contains("fallback none")
                          .contains("checkout head " + f.sha + " clean")
                          .contains("smoke version " + f.sha)
                          .containsPattern("smoke terms derive agent xmx [0-9]+");
        assertThat(f.traceText()).as("<<packaged without tests, stamped with SHA, over the pinned Terra repo>>")
                                 .contains("-DskipTests")
                                 .contains("-Dtemper.tip=" + f.sha)
                                 .contains("clean verify")
                                 .contains("-Dmaven.repo.local.tail=" + f.remote.resolve("work/terra-96f7df9ae661"))
                                 .contains("mvn-head " + f.sha);
    }

    @Test
    void theTipMovingAfterTheGatePackagesTheGatedShaNeverTheNewTip() throws Exception {
        f.onView("git -C '" + f.src + "' -c user.email=t@example.invalid -c user.name=t commit -q --allow-empty -m moved");

        var r = f.releaseSha();
        var moved = f.git("rev-parse", "HEAD").out().trim();

        assertThat(moved).as("<<the fixture's main did move during the gate>>").isNotEqualTo(f.sha);
        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(f.published()).contains(f.sha + "/agent-" + f.sha + ".tar").noneMatch(p -> p.contains(moved));
        assertThat(f.traceText()).contains("mvn-head " + f.sha).doesNotContain("mvn-head " + moved);
    }

    @Test
    void aBinaryStampedWithAnotherShaIsRefused() throws Exception {
        f.mvnMode = "other-version";

        var r = f.releaseSha();

        refusedUnpublished(r, "the jar answers another SHA");
        assertThat(r.out()).contains("2222222222222222222222222222222222222222");
    }

    @Test
    void aBrokenJarFailsTheSmoke_thePositiveControl() throws Exception {
        f.mvnMode = "broken-jar";

        refusedUnpublished(f.releaseSha(), "the jar does not run");
    }

    @Test
    void aBrokenTemperTermsFailsTheSmokeOp() throws Exception {
        f.mvnMode = "broken-terms";

        var r = f.releaseSha();

        refusedUnpublished(r, "the bundle's temper-terms fails the derive");
        assertThat(r.out()).contains("temper-terms");
    }

    @Test
    void aRedBuildIsRefused() throws Exception {
        f.mvnMode = "fail";

        refusedUnpublished(f.releaseSha(), "the package build failed");
    }

    @Test
    void anExistingCheckoutOfShaOnTheHostIsRefused_theCheckoutMustBeFresh() throws Exception {
        Files.createDirectories(f.remote.resolve("work/rel-" + f.sha));

        var r = f.releaseSha();

        refusedUnpublished(r, "not a fresh checkout");
        assertThat(f.traceText()).doesNotContain("mvn ");
    }

    @Test
    void anAlreadyPublishedReleaseIsNeverReplaced() throws Exception {
        Files.createDirectories(f.released(f.sha));
        Files.writeString(f.released(f.sha).resolve("RELEASE-RECORD"), "earlier\n");

        var r = f.releaseSha();

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(Files.readString(f.released(f.sha).resolve("RELEASE-RECORD"))).isEqualTo("earlier\n");
        assertThat(f.traceText()).doesNotContain("mvn ");
    }

    @Test
    void aShaTheCheckoutDoesNotHoldIsRefusedBeforeAnythingIsShipped() throws Exception {
        var absent = "3333333333333333333333333333333333333333";

        f.list(ReleaseFixture.run(8, absent, "push", "main", "completed", "success"));
        f.view(8, ReleaseFixture.view(8, absent, "push", "main", "completed", "success", ReleaseFixture.jobs(java.util.Map.of())));

        var r = f.release("--sha", absent, "--wait", "0", "--poll", "0");

        refusedUnpublished(r, "no such commit to bundle");
        assertThat(f.traceText()).doesNotContain("ssh ");
    }
}
