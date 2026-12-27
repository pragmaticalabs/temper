package org.pragmatica.temper.v2.ops.release;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// release-gate lets a commit through only on its own newest completed CI run of a push to main, with ci-ok and heavy-ok each once and successful.
class ReleaseGateTest {
    @TempDir
    Path work;

    ReleaseFixture f;

    @BeforeEach
    void fixture() throws Exception {
        f = new ReleaseFixture(work, "");
    }

    private static String run(long id, String sha, String event, String branch, String status) {
        return "{\"databaseId\":%d,\"headSha\":\"%s\",\"event\":\"%s\",\"headBranch\":\"%s\",\"status\":\"%s\"}".formatted(id, sha, event, branch, status);
    }

    private static String job(String name, String conclusion) {
        return "{\"name\":\"%s\",\"conclusion\":\"%s\"}".formatted(name, conclusion);
    }

    private void runs(String... runs) throws Exception {
        Files.writeString(f.gh.resolve("list.json"), "[" + String.join(",", runs) + "]");
    }

    private void jobs(long id, String... jobs) throws Exception {
        Files.writeString(f.gh.resolve("view-" + id + ".json"), "{\"jobs\":[" + String.join(",", jobs) + "]}");
    }

    private void refused(String says) throws Exception {
        var r = f.gate();

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("REFUSE").contains(says);
    }

    @Test
    void aGreenRunAtTheCommitPasses() throws Exception {
        runs(run(7, f.sha, "push", "main", "completed"));
        jobs(7, job("v2", "success"), job("ci-ok", "success"), job("heavy-ok", "success"));

        var r = f.gate();

        assertThat(r.rc()).as(r.out()).isZero();
    }

    @Test
    void theNewestRunIsJudged_notAnOlderGreenOne() throws Exception {
        runs(run(7, f.sha, "push", "main", "completed"), run(9, f.sha, "push", "main", "completed"));
        jobs(7, job("ci-ok", "success"), job("heavy-ok", "success"));
        jobs(9, job("ci-ok", "failure"), job("heavy-ok", "success"));

        refused("ci-ok of CI run 9 is 'failure'");
    }

    @Test
    void aJobThatFailedWasSkippedOrIsMissingRefuses() throws Exception {
        runs(run(7, f.sha, "push", "main", "completed"));
        jobs(7, job("ci-ok", "success"), job("heavy-ok", "skipped"));
        refused("heavy-ok of CI run 7 is 'skipped'");
        jobs(7, job("ci-ok", "success"));
        refused("heavy-ok of CI run 7 is ''");
        jobs(7, job("ci-ok", "success"), job("ci-ok", "failure"), job("heavy-ok", "success"));
        refused("ci-ok of CI run 7 is 'success,failure'");
    }

    @Test
    void aRunOfAnotherCommitBranchOrEventDoesNotCount() throws Exception {
        runs(run(7, "1".repeat(40), "push", "main", "completed"), run(8, f.sha, "push", "other", "completed"), run(9, f.sha, "pull_request", "main", "completed"));
        refused("no CI run of a push to main");
        runs();
        refused("no CI run of a push to main");
    }

    @Test
    void aRunStillGoingRefuses() throws Exception {
        runs(run(7, f.sha, "push", "main", "in_progress"));
        refused("not completed");
    }

    @Test
    void aFailingGhRefuses() throws Exception {
        refused("cannot list the CI runs");
    }
}
