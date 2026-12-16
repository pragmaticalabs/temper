package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.window.OwnSnapshot;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import static org.assertj.core.api.Assertions.assertThat;

/// I-W1 (C-364, order): a seal reads exactly ONE snapshot of the job's own `memory.events`, taken after the main process ended, and is ordered after it: the seal cannot run before the snapshot exists, or, once a bound expires, it
/// seals `unreadable`. Host evidence (#364 B): the unit's `ExecStopPost` copy landed 2.6 s after the seal ran, so a passing job sealed `unreadable`. Every test here goes through the production wiring (`AgentMain`'s `RunWindow`,
/// `Sealer`, the poll loop) over a copy that appears only after a delay, with the unit's cgroup gone as systemd removes it. Time is a `SteppedClock` the wiring is built over (`AgentSeams.clock`) and the test moves: the delays are
/// the host's 2.6 s and 30 s, past the bound, and no test sleeps.
class TheSealReadsOneSnapshotOfTheOwnWindowTest {
    private static final String COPY_NONE = "low 0\nhigh 0\nmax 0\noom 0\noom_kill 0\noom_group_kill 0\n";
    private static final String COPY_OWN_OOM = "low 0\nhigh 0\nmax 4\noom 1\noom_kill 1\noom_group_kill 0\n";
    private static final Duration HOST_DELAY = Duration.ofMillis(2_600);
    private static final Duration PAST_ANY_BOUND = Duration.ofSeconds(30);
    /// The unit's main exit, as `UnitShowFixture.ended` states it: the bound is counted from it.
    private static final Instant ENDED = Instant.parse("2026-12-04T20:49:30Z");

    private static void land(SealedRealRun.Sealing run, String copy) throws IOException {
        ReportFixture.text(run.outDir().resolve(UnitArgv.OWN_EVENTS), copy);
    }

    @Test
    void aPassingJobWhoseCopyLandsTwoPointSixSecondsAfterTheSealWouldHaveRunIsSealedFromTheCopyNotUnreadable(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        var clock = new SteppedClock(ENDED);
        var run = SealedRealRun.begin(root, state, hostRoot, UnitShowFixture.ended("success", "exited", 0), host -> host.ownGone(SealFixture.JOB), out -> {}, workspace -> {}, clock);

        run.poll();
        assertThat(run.sealed()).as("the poll at the moment the seal would have run: no snapshot, inside the bound, nothing is sealed").isFalse();
        clock.advance(HOST_DELAY);
        land(run, COPY_NONE);
        run.poll();

        assertThat(run.record().window()).as("the window of a passing job whose snapshot exists 2.6 s late").isEqualTo(WindowKills.NONE);
        assertThat(run.record().cause().or("")).doesNotContain("window unreadable");
    }

    @Test
    void anOwnOomWhoseCopyLandsTwoPointSixSecondsAfterTheSealWouldHaveRunIsSealedAsTheJobsOwn(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        var clock = new SteppedClock(ENDED);
        var run = SealedRealRun.begin(root, state, hostRoot, UnitShowFixture.ended("oom-kill", "killed", 9), host -> host.ownGone(SealFixture.JOB).root("temper.slice", 2, 2), out -> {}, workspace -> {}, clock);

        run.poll();
        assertThat(run.sealed()).isFalse();
        clock.advance(HOST_DELAY);
        land(run, COPY_OWN_OOM);
        run.poll();

        assertThat(run.record().exit()).isEqualTo(Exit.Oom.oom());
        assertThat(run.record().window()).isEqualTo(WindowKills.OWN);
    }

    /// The bound: a copy later than any bound is never waited for, and the seal never falls back to the live cgroup (here still present and quiet, the input on which a live read claims a window nobody snapshotted) and never
    /// reads zero: it seals `unreadable`. The copy that lands at 30 s changes nothing: the record is sealed.
    @Test
    void aCopyThatLandsPastTheBoundSealsUnreadableNeverALiveReadAndNeverZero(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        var clock = new SteppedClock(ENDED);
        var run = SealedRealRun.begin(root, state, hostRoot, UnitShowFixture.ended("success", "exited", 0), host -> {}, out -> {}, workspace -> {}, clock);

        run.poll();
        clock.advance(OwnSnapshot.BOUND.minusMillis(1));
        run.poll();
        assertThat(run.sealed()).as("one millisecond inside the bound: still waiting").isFalse();
        clock.advance(Duration.ofMillis(1));
        run.poll();

        assertThat(run.sealed()).isTrue();
        assertThat(run.record().window()).as("no snapshot within the bound: unreadable, not the live cgroup's zeros").isEqualTo(WindowKills.UNREADABLE);
        clock.advance(PAST_ANY_BOUND);
        land(run, COPY_NONE);
        run.poll();
        assertThat(run.record().window()).as("the copy that came at 30 s is not read: the record is sealed").isEqualTo(WindowKills.UNREADABLE);
    }

    /// An agent that restarts while a seal waits loses nothing and reads nothing live: the wait is counted from the unit's own exit time and the copy, both on the host, so the new agent's first poll asks the same question.
    @Test
    void anAgentThatRestartsWhileTheSealWaitsSealsFromTheCopyWhenItLandsAndNeverFromALiveRead(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        var clock = new SteppedClock(ENDED);
        var run = SealedRealRun.begin(root, state, hostRoot, UnitShowFixture.ended("success", "exited", 0), host -> {}, out -> {}, workspace -> {}, clock);

        run.poll();
        run.restart();
        run.poll();
        assertThat(run.sealed()).as("the restarted agent still waits").isFalse();
        clock.advance(HOST_DELAY);
        land(run, COPY_OWN_OOM);
        run.poll();

        assertThat(run.record().window()).isEqualTo(WindowKills.OWN);
    }

    @Test
    void anAgentThatRestartsPastTheBoundSealsUnreadableNotFromALiveRead(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        var clock = new SteppedClock(ENDED);
        var run = SealedRealRun.begin(root, state, hostRoot, UnitShowFixture.ended("success", "exited", 0), host -> {}, out -> {}, workspace -> {}, clock);

        run.poll();
        clock.advance(PAST_ANY_BOUND);
        run.restart();
        run.poll();

        assertThat(run.record().window()).isEqualTo(WindowKills.UNREADABLE);
    }
}
