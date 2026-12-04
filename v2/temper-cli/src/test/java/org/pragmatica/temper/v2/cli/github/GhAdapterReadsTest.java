package org.pragmatica.temper.v2.cli.github;

import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.github.GhWorld.*;

/// The gh adapter against the executable fake: every port read round-trips, and a `gh` that fails, hangs, is missing or answers junk is a typed
/// `GitHubError`, never an empty list or a default.
class GhAdapterReadsTest {
    @TempDir
    Path tmp;

    @Test
    void pull_roundTripsEveryField() {
        var world = create(tmp);

        var pull = value(world.github().pull(7));

        assertThat(pull.nodeId()).isEqualTo(NODE);
        assertThat(pull.state()).isEqualTo(PullState.OPEN);
        assertThat(pull.baseRef()).isEqualTo(BASE);
        assertThat(pull.headOid()).isEqualTo(H1);
        assertThat(pull.draft()).isTrue();
        assertThat(pull.mergedAt().isEmpty()).isTrue();
        assertThat(pull.inQueue()).isFalse();
    }

    @Test
    void pull_ofAQueuedPr_isInQueue_andOfAMergedPr_carriesMergedAt() {
        var world = create(tmp).set("draft", "false");
        world.github().enqueue(NODE, H1);
        assertThat(value(world.github().pull(7)).inQueue()).isTrue();

        world.set("state", "MERGED").set("merged_at", T1);
        var merged = value(world.github().pull(7));

        assertThat(merged.state()).isEqualTo(PullState.MERGED);
        assertThat(merged.mergedAt().map(at -> at.text()).or("none")).isEqualTo(T1);
    }

    @Test
    void requiredChecks_isTheContextsOfTheRequiredStatusChecksRule_otherRulesIgnored() {
        assertThat(value(create(tmp).github().requiredChecks(BASE))).containsExactly("build", "test");
    }

    @Test
    void checkRuns_roundTripNameStatusConclusionAndTimes() {
        var world = create(tmp).runs(H1, "build completed success " + T0 + " " + T1, "test queued - " + T0 + " -");

        var runs = value(world.github().checkRuns(H1));

        assertThat(names(runs)).containsExactly("build", "test");
        assertThat(runs.get(0).conclusion().or("none")).isEqualTo("success");
        assertThat(runs.get(0).completedAt().map(at -> at.text()).or("none")).isEqualTo(T1);
        assertThat(runs.get(1).status()).isEqualTo("queued");
        assertThat(runs.get(1).conclusion().isEmpty()).isTrue();
        assertThat(runs.get(1).completedAt().isEmpty()).isTrue();
    }

    @Test
    void checkRunsOfACommitWithNoRuns_isAnEmptyListNotAnError() {
        assertThat(value(create(tmp).github().checkRuns(H2))).isEmpty();
    }

    @Test
    void ghExitNonZero_isCallFailedOnEveryRead_neverAnEmptyList() {
        var github = create(tmp).set("mode", "fail").github();

        assertThat(cause(github.requiredChecks(BASE))).isInstanceOf(GitHubError.CallFailed.class);
        assertThat(cause(github.checkRuns(H1))).isInstanceOf(GitHubError.CallFailed.class);
        assertThat(cause(github.pull(7))).isInstanceOf(GitHubError.CallFailed.class);
        assertThat(cause(github.pull(7)).message()).contains("exited 1").contains("fake failure");
    }

    @Test
    void htmlOnStdout_isUnreadable() {
        var github = create(tmp).set("mode", "garbage").github();

        assertThat(cause(github.requiredChecks(BASE))).isInstanceOf(GitHubError.Unreadable.class);
        assertThat(cause(github.pull(7))).isInstanceOf(GitHubError.Unreadable.class);
    }

    @Test
    void aGhThatHangs_isKilledAtTheDeadline_asTimedOut() {
        var world = create(tmp).set("mode", "hang");

        var read = world.github(REPO, Duration.ofSeconds(3), tmp.resolve("bin").toString()).checkRuns(H1);

        assertThat(cause(read)).isInstanceOf(GitHubError.TimedOut.class);
    }

    @Test
    void ghMissingFromThePath_isNotRunnable() {
        var world = create(tmp);

        var read = world.github(REPO, Duration.ofSeconds(30), world.emptyBin().toString()).requiredChecks(BASE);

        assertThat(cause(read)).isInstanceOf(GitHubError.NotRunnable.class);
    }

    @Test
    void theConfiguredRepoIsTheOneAsked_anotherRepoIsRefused() {
        var world = create(tmp);
        var other = world.github("someone/else", Duration.ofSeconds(30), tmp.resolve("bin").toString());

        assertThat(other.pull(7).isFailure()).isTrue();
        assertThat(other.checkRuns(H1).isFailure()).isTrue();
    }

    @Test
    void aPullThatIsNotThere_isAFailure() {
        assertThat(create(tmp).github().pull(8).isFailure()).isTrue();
    }
}
