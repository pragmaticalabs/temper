package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.unit.UnitSettle;
import org.pragmatica.temper.v2.agent.window.OwnSnapshot;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import static org.assertj.core.api.Assertions.assertThat;

/// I-W1 (C-364, C-398, order): a seal reads exactly ONE snapshot of the job's own `memory.events`, the copy the unit's `ExecStopPost` makes, and is ordered after it by the unit's END STATE, not by elapsed time: it reads only once the
/// unit is `inactive`/`failed` (systemd reaches those after `ExecStopPost` returned). A job that exited 0 sits in `active`/`exited` (`RemainAfterExit=yes`) until it is stopped, so the seal stops it itself and the stop returns only after
/// `ExecStopPost` (the c14/c15 smokes: the copy landed 11-12 s after the end, at the release's stop). Every test here goes through the production wiring (`AgentMain`'s `RunWindow`, `UnitSettle`, `Sealer`, the poll loop) with the unit's cgroup
/// gone as systemd removes it, a stop whose `ExecStopPost` takes as long as the test says, and a `SteppedClock` (`AgentSeams.clock`) the test moves: no test sleeps.
class TheSealReadsOneSnapshotOfTheOwnWindowTest {
    private static final String COPY_NONE = "low 0\nhigh 0\nmax 0\noom 0\noom_kill 0\noom_group_kill 0\n";
    private static final String COPY_OWN_OOM = "low 0\nhigh 0\nmax 4\noom 1\noom_kill 1\noom_group_kill 0\n";
    private static final Duration SLOW_STOP_POST = Duration.ofSeconds(30);
    /// The unit's main exit, as `UnitShowFixture.ended` states it: the hang guard is counted from it.
    private static final Instant ENDED = Instant.parse("2026-12-04T20:49:30Z");

    private static void land(SealedRealRun.Sealing run, String copy) {
        try {
            ReportFixture.text(run.outDir().resolve(UnitArgv.OWN_EVENTS), copy);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /// The stop of a unit whose `ExecStopPost` takes `delay` and then leaves `copy`.
    private static Runnable stopPost(SealedRealRun.Sealing run, SteppedClock clock, Duration delay, String copy) {
        return () -> {
            clock.advance(delay);
            land(run, copy);
        };
    }

    @Test
    void aPassingJobWhoseExecStopPostTakesThirtySecondsIsSealedWithTheWindowFromTheCopy(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        var clock = new SteppedClock(ENDED);
        var run = SealedRealRun.begin(root, state, hostRoot, UnitShowFixture.ended("success", "exited", 0), host -> host.ownGone(SealFixture.JOB), out -> {}, workspace -> {}, clock);

        run.whenStopped(stopPost(run, clock, SLOW_STOP_POST, COPY_NONE));
        run.poll();

        assertThat(run.record().window()).as("the window of a passing job whose ExecStopPost took 30 s").isEqualTo(WindowKills.NONE);
        assertThat(run.record().cause().or("")).doesNotContain("window unreadable");
        assertThat(run.stops()).as("the seal's stop that waits for ExecStopPost, then the release").isEqualTo(2);
    }

    @Test
    void anOwnOomWhoseExecStopPostTakesThirtySecondsIsSealedAsTheJobsOwn(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        var clock = new SteppedClock(ENDED);
        var run = SealedRealRun.begin(root, state, hostRoot, UnitShowFixture.ended("oom-kill", "killed", 9), host -> host.ownGone(SealFixture.JOB).root("temper.slice", 2, 2), out -> {}, workspace -> {}, clock);

        run.whenStopped(stopPost(run, clock, SLOW_STOP_POST, COPY_OWN_OOM));
        run.poll();

        assertThat(run.record().exit()).isEqualTo(Exit.Oom.oom());
        assertThat(run.record().window()).isEqualTo(WindowKills.OWN);
    }

    /// A failed exit went through `ExecStopPost` by itself (`failed`): the copy is already there and the seal stops nothing before the record.
    @Test
    void aUnitThatAlreadyFailedIsReadAtOnceWithoutAStopBeforeTheRecord(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        var clock = new SteppedClock(ENDED);
        var run = SealedRealRun.begin(root, state, hostRoot, UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 1), host -> host.ownGone(SealFixture.JOB), out -> {}, workspace -> {}, clock);

        land(run, COPY_OWN_OOM);
        run.poll();

        assertThat(run.record().window()).isEqualTo(WindowKills.OWN);
        assertThat(run.stops()).as("only the release").isEqualTo(1);
    }

    /// Named cause A: the end state was reached and no copy is there (the `-` copy failed): `unreadable` WITH the name, whatever the clock says, and never a live read of the cgroup (here present and quiet) and never zero.
    @Test
    void aCopyMissingAfterTheEndStateSealsUnreadableWithTheNamedCauseNeverALiveReadNeverZero(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        var clock = new SteppedClock(ENDED);
        var run = SealedRealRun.begin(root, state, hostRoot, UnitShowFixture.ended("success", "exited", 0), host -> {}, out -> {}, workspace -> {}, clock);

        run.whenStopped(clock::instant);
        run.poll();

        assertThat(run.record().window()).isEqualTo(WindowKills.UNREADABLE);
        assertThat(run.record().cause().or("")).contains(OwnSnapshot.COPY_MISSING);
    }

    /// Named cause B: a unit that never leaves `deactivating` is waited for (nothing sealed, no stop) inside the hang guard, and past it seals `unreadable` with its own name, distinct from A.
    @Test
    void aUnitThatNeverLeavesDeactivatingWaitsThenSealsUnreadableWithTheHangGuardCause(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        var clock = new SteppedClock(ENDED);
        var run = SealedRealRun.begin(root, state, hostRoot, UnitShowFixture.shown("deactivating", "stop-post", "success", "exited", 0), host -> {}, out -> {}, workspace -> {}, clock);

        run.poll();
        clock.advance(Duration.ofSeconds(30).multipliedBy(UnitSettle.GUARD_FACTOR).minusMillis(1));
        run.poll();
        assertThat(run.sealed()).as("one millisecond inside the guard: still waiting").isFalse();
        assertThat(run.stops()).as("a unit that is already stopping is not stopped again").isZero();
        clock.advance(Duration.ofMillis(1));
        run.poll();

        assertThat(run.record().window()).isEqualTo(WindowKills.UNREADABLE);
        assertThat(run.record().cause().or("")).contains(UnitSettle.NOT_SETTLED).doesNotContain(OwnSnapshot.COPY_MISSING);
    }

    /// An agent that restarts while the seal waits loses nothing: the wait is the unit's state and its exit time, both on the host.
    @Test
    void anAgentThatRestartsWhileTheUnitIsStillStoppingSealsFromTheCopyOnceItHasSettled(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        var clock = new SteppedClock(ENDED);
        var run = SealedRealRun.begin(root, state, hostRoot, UnitShowFixture.shown("deactivating", "stop-post", "success", "exited", 0), host -> {}, out -> {}, workspace -> {}, clock);

        run.poll();
        run.restart();
        run.poll();
        assertThat(run.sealed()).as("the restarted agent still waits").isFalse();
    }
}
