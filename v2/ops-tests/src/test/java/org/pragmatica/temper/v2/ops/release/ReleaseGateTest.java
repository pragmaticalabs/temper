package org.pragmatica.temper.v2.ops.release;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.ops.release.ReleaseFixture.job;
import static org.pragmatica.temper.v2.ops.release.ReleaseFixture.jobs;
import static org.pragmatica.temper.v2.ops.release.ReleaseFixture.run;
import static org.pragmatica.temper.v2.ops.release.ReleaseFixture.view;

/// C-RELEASE-R1 (a): temper-release packages SHA only when the CI run of a push to main at exactly SHA concluded, and every required job's OWN
/// conclusion is success (not the run summary). Each refusal exits 3, packages nothing (no ssh at all) and publishes nothing.
class ReleaseGateTest {
    @TempDir
    Path work;

    ReleaseFixture f;

    @BeforeEach
    void fixture() throws Exception {
        f = new ReleaseFixture(work);
    }

    private void refusedBeforePackaging(ReleaseFixture.Out r, String why) throws Exception {
        assertThat(r.rc()).as("<<refused: %s>> %s", why, r.out()).isEqualTo(3);
        assertThat(r.out()).contains("REFUSE");
        assertThat(f.traceText()).as("<<nothing shipped to the build host>>").doesNotContain("ssh ");
        assertThat(f.published()).as("<<nothing published>>").isEmpty();
    }

    @Test
    void theRecordedGreenRunAt6545c85c8PassesTheCheck() throws Exception {
        var sha = "6545c85c826c785b0f4e7bc40817e170be5897df";

        Files.writeString(f.gh.resolve("list.json"), ReleaseFixture.resource("list-6545c85c8.json"));
        Files.writeString(f.gh.resolve("view-48397491339.json"), ReleaseFixture.resource("view-48397491339.json"));
        f.tip(sha);

        var r = f.release("--check", "--sha", sha, "--wait", "0", "--poll", "0");

        assertThat(r.rc()).as("<<the real run 48397491339 is green>> %s", r.out()).isZero();
        assertThat(r.out()).contains("gate: GREEN run 48397491339");
        assertThat(f.traceText()).doesNotContain("ssh ");
    }

    @Test
    void aGreenPrHeadRunWithAnIdenticalTreeButAnotherShaIsRefused() throws Exception {
        f.list(run(9, ReleaseFixture.OTHER, "pull_request", "feat/x", "completed", "success"));
        f.view(9, view(9, ReleaseFixture.OTHER, "pull_request", "feat/x", "completed", "success", jobs(Map.of())));

        refusedBeforePackaging(f.releaseSha(), "a PR run at another SHA");
    }

    @Test
    void aListThatOffersAPushRunWhoseViewIsAnotherShaIsRefused() throws Exception {
        f.list(run(9, f.sha, "push", "main", "completed", "success"));
        f.view(9, view(9, ReleaseFixture.OTHER, "push", "main", "completed", "success", jobs(Map.of())));

        refusedBeforePackaging(f.releaseSha(), "the run viewed is not at SHA");
    }

    @Test
    void aPushRunAtShaOnAnotherBranchIsRefused() throws Exception {
        f.list(run(9, f.sha, "push", "m1", "completed", "success"));
        f.view(9, view(9, f.sha, "push", "m1", "completed", "success", jobs(Map.of())));

        refusedBeforePackaging(f.releaseSha(), "a push to m1, not main");
    }

    @Test
    void aRunStillInProgressAtTheDeadlineIsRefused() throws Exception {
        f.list(run(7, f.sha, "push", "main", "in_progress", ""));
        f.view(7, view(7, f.sha, "push", "main", "in_progress", "", jobs(Map.of("v2", job("v2", "in_progress", "", 3)))));

        var r = f.releaseSha();

        refusedBeforePackaging(r, "in progress");
        assertThat(r.out()).contains("not finished");
    }

    @Test
    void aCancelledRunIsRefusedAtOnceWithoutWaiting() throws Exception {
        f.list(run(7, f.sha, "push", "main", "completed", "cancelled"));
        f.view(7, view(7, f.sha, "push", "main", "completed", "cancelled", jobs(Map.of("v2", job("v2", "completed", "cancelled", 3)))));

        var r = f.release("--sha", f.sha, "--wait", "600", "--poll", "1");

        refusedBeforePackaging(r, "cancelled");
        assertThat(f.ghViews()).as("<<a concluded run is judged once, never waited on>>").isEqualTo(1);
    }

    @Test
    void oneRequiredJobSkippedIsRefusedEvenWhenTheRunSummarySaysSuccess() throws Exception {
        f.list(run(7, f.sha, "push", "main", "completed", "success"));
        f.view(7, view(7, f.sha, "push", "main", "completed", "success", jobs(Map.of("v2-ops-sum", job("v2-ops-sum", "completed", "skipped", 0)))));

        var r = f.releaseSha();

        refusedBeforePackaging(r, "v2-ops-sum skipped");
        assertThat(r.out()).contains("v2-ops-sum");
    }

    @Test
    void aSuccessJobThatRanNoStepIsRefused() throws Exception {
        f.list(run(7, f.sha, "push", "main", "completed", "success"));
        f.view(7, view(7, f.sha, "push", "main", "completed", "success", jobs(Map.of("v2", job("v2", "completed", "success", 0)))));

        refusedBeforePackaging(f.releaseSha(), "v2 success with no step: a skip by another name");
    }

    @Test
    void oneMatrixShardMissingIsRefused() throws Exception {
        var shardless = ReleaseFixture.REQUIRED.stream().filter(name -> !name.equals("v2-ops (5/5)")).map(ReleaseFixture::green).toList();

        f.list(run(7, f.sha, "push", "main", "completed", "success"));
        f.view(7, view(7, f.sha, "push", "main", "completed", "success", shardless));

        var r = f.releaseSha();

        refusedBeforePackaging(r, "shard 5 absent");
        assertThat(r.out()).contains("v2-ops (5/5)");
    }

    @Test
    void aRequiredJobThatFailedIsRefused() throws Exception {
        f.list(run(7, f.sha, "push", "main", "completed", "failure"));
        f.view(7, view(7, f.sha, "push", "main", "completed", "failure", jobs(Map.of("v2-ops (3/5)", job("v2-ops (3/5)", "completed", "failure", 9)))));

        refusedBeforePackaging(f.releaseSha(), "shard 3 red");
    }

    @Test
    void noRunAtShaIsRefusedAndNoOlderGreenRunIsUsed() throws Exception {
        f.list(run(5, ReleaseFixture.OTHER, "push", "main", "completed", "success"));
        f.view(5, view(5, ReleaseFixture.OTHER, "push", "main", "completed", "success", jobs(Map.of())));

        var r = f.releaseSha();

        refusedBeforePackaging(r, "only an older SHA is green");
        assertThat(r.out()).doesNotContain(ReleaseFixture.OTHER);
    }

    @Test
    void aRunThatIsNotYetCreatedThenInProgressThenGreenIsWaitedFor() throws Exception {
        f.listAt(1);
        f.listAt(2, run(7, f.sha, "push", "main", "in_progress", ""));
        f.listAt(3, run(7, f.sha, "push", "main", "completed", "success"));
        f.viewAt(7, 1, view(7, f.sha, "push", "main", "in_progress", "", jobs(Map.of("ci-ok", job("ci-ok", "queued", "", 0)))));
        f.viewAt(7, 2, view(7, f.sha, "push", "main", "completed", "success", jobs(Map.of())));
        f.tip(f.sha);

        var r = f.release("--check", "--sha", f.sha, "--wait", "60", "--poll", "0");

        assertThat(r.rc()).as("<<waited, then green>> %s", r.out()).isZero();
        assertThat(r.out()).contains("gate: GREEN run 7");
        assertThat(f.ghViews()).isEqualTo(2);
    }

    @Test
    void aGreenShaThatIsNoLongerMainsTipIsRefused() throws Exception {
        f.greenAtSha();
        f.tip(ReleaseFixture.OTHER);

        var r = f.releaseSha();

        refusedBeforePackaging(r, "SHA is green but main moved on: an older green SHA");
        assertThat(r.out()).contains("is not main's TIP").contains(ReleaseFixture.OTHER);
    }

    @Test
    void anOlderGreenShaIsReleasedOnlyUnderFallback_andTheRecordNamesIt() throws Exception {
        f.greenAtSha();
        f.tip(ReleaseFixture.OTHER);

        var r = f.releaseSha("--fallback");

        assertThat(r.rc()).as(r.out()).isZero();

        var record = Files.readString(f.released(f.sha).resolve("RELEASE-RECORD"));

        assertThat(record).contains("tip-at-gate " + ReleaseFixture.OTHER)
                          .contains("fallback " + f.sha + " is not the TIP " + ReleaseFixture.OTHER + " (--fallback)")
                          .doesNotContain("fallback none");
    }

    @Test
    void theRecordStatesTheTipAtTheGate() throws Exception {
        f.greenAtSha();

        var r = f.releaseSha();

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(Files.readString(f.released(f.sha).resolve("RELEASE-RECORD"))).contains("tip-at-gate " + f.sha).contains("fallback none");
    }

    @Test
    void checkModeNeverPackages() throws Exception {
        f.greenAtSha();

        var r = f.release("--check", "--sha", f.sha, "--wait", "0", "--poll", "0");

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(f.traceText()).doesNotContain("ssh ");
        assertThat(f.published()).isEmpty();
    }

    @Test
    void aShaThatIsNot40LowercaseHexIsAUsageError() throws Exception {
        for (var bad : List.of("6545c85c8", "main", "6545C85C826C785B0F4E7BC40817E170BE5897DF")) {
            assertThat(f.release("--sha", bad).rc()).as("<<%s>>", bad).isEqualTo(2);
        }
        assertThat(f.release().rc()).as("<<no --sha>>").isEqualTo(2);
        assertThat(f.traceText()).isEmpty();
    }
}
