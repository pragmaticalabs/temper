package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import static org.assertj.core.api.Assertions.assertThat;

/// I-W1 (C-364, order): a seal reads exactly ONE snapshot of the job's own `memory.events`, taken after the main process ended, and is ordered after it: the seal cannot run before the snapshot exists, or, once a bound expires, it
/// seals `unreadable`. Host evidence (#364 B): the unit's `ExecStopPost` copy landed 2.6 s after the seal ran, so a passing job sealed `unreadable`. Every test here goes through the production wiring (`AgentMain`'s `RunWindow`,
/// `Sealer`, the poll loop) over a copy that appears only after a delay, with the unit's cgroup gone as systemd removes it.
class TheSealReadsOneSnapshotOfTheOwnWindowTest {
    private static final String COPY_NONE = "low 0\nhigh 0\nmax 0\noom 0\noom_kill 0\noom_group_kill 0\n";
    private static final String COPY_OWN_OOM = "low 0\nhigh 0\nmax 4\noom 1\noom_kill 1\noom_group_kill 0\n";
    private static final long HOST_DELAY_MILLIS = 2_600;
    private static final long PAST_ANY_BOUND_MILLIS = 30_000;

    /// The copy of the unit's `memory.events` appears `delayMillis` after the seal started, written whole (a rename) as `cp` does not guarantee but the read must never see half of.
    private static Consumer<Path> landing(ScheduledExecutorService clock, String copy, long delayMillis) {
        return out -> clock.schedule(() -> land(out, copy), delayMillis, TimeUnit.MILLISECONDS);
    }

    private static void land(Path out, String copy) {
        try {
            var part = Files.writeString(out.resolve("own-memory.events.part"), copy);

            Files.move(part, out.resolve(UnitArgv.OWN_EVENTS));
        } catch (IOException e) {
            // the test directory is gone: the copy came after the test ended
        }
    }

    @Test
    void aPassingJobWhoseCopyLandsTwoPointSixSecondsAfterTheSealWouldHaveRunIsSealedFromTheCopyNotUnreadable(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        var clock = Executors.newSingleThreadScheduledExecutor();

        try {
            var record = SealedRealRun.record(root,
                                              state,
                                              hostRoot,
                                              UnitShowFixture.ended("success", "exited", 0),
                                              host -> host.ownGone(SealFixture.JOB),
                                              landing(clock, COPY_NONE, HOST_DELAY_MILLIS));

            assertThat(record.window()).as("the window of a passing job whose snapshot exists 2.6 s late").isEqualTo(WindowKills.NONE);
            assertThat(record.cause().or("")).doesNotContain("window unreadable");
        } finally {
            clock.shutdownNow();
        }
    }

    @Test
    void anOwnOomWhoseCopyLandsTwoPointSixSecondsAfterTheSealWouldHaveRunIsSealedAsTheJobsOwn(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        var clock = Executors.newSingleThreadScheduledExecutor();

        try {
            var record = SealedRealRun.record(root,
                                              state,
                                              hostRoot,
                                              UnitShowFixture.ended("oom-kill", "killed", 9),
                                              host -> host.ownGone(SealFixture.JOB).root("temper.slice", 2, 2),
                                              landing(clock, COPY_OWN_OOM, HOST_DELAY_MILLIS));

            assertThat(record.exit()).isEqualTo(Exit.Oom.oom());
            assertThat(record.window()).isEqualTo(WindowKills.OWN);
        } finally {
            clock.shutdownNow();
        }
    }

    /// The bound: a copy later than any bound is never waited for, and the seal never falls back to the live cgroup (here still present and quiet, the input on which a live read claims a window nobody snapshotted) and never
    /// reads zero: it seals `unreadable`.
    @Test
    void aCopyThatLandsPastTheBoundSealsUnreadableNeverALiveReadAndNeverZero(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        var clock = Executors.newSingleThreadScheduledExecutor();

        try {
            var record = SealedRealRun.record(root,
                                              state,
                                              hostRoot,
                                              UnitShowFixture.ended("success", "exited", 0),
                                              host -> {},
                                              landing(clock, COPY_NONE, PAST_ANY_BOUND_MILLIS));

            assertThat(record.window()).as("no snapshot within the bound: unreadable, not the live cgroup's zeros").isEqualTo(WindowKills.UNREADABLE);
        } finally {
            clock.shutdownNow();
        }
    }
}
