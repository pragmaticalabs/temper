package org.pragmatica.temper.v2.agent;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.window.WindowTable;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import static org.assertj.core.api.Assertions.assertThat;

/// AD5a's one verdict table (D852-872, S135-137): one fake counter set per row, the order of the rows (first match wins), the
/// conservative edge, the masked-limit case and the two real-data fixtures (G12: D892's numbers).
class WindowTableTest {
    private static final Exit FAILED = Exit.Exited.exited(1);
    private static final Exit OOM = Exit.Oom.oom();

    private static WindowKills of(DeltaFixture counters, Exit exit) {
        return WindowTable.window(counters.deltas(), exit);
    }

    @Test
    void row1NRestartsOrActiveEnterChangedReadsDockerRestart() {
        assertThat(of(DeltaFixture.quiet().dockerRestart(), FAILED)).isEqualTo(WindowKills.DOCKER_RESTART);
    }

    @Test
    void row1PrecedesEveryOtherRow() {
        var everything = DeltaFixture.quiet().dockerRestart().vmstat(5).root("user.slice", 5, 0).journalLine()
                                     .dep(1).queueLocal(1).own(1, 1);

        assertThat(of(everything, OOM)).isEqualTo(WindowKills.DOCKER_RESTART);
    }

    /// I-W2 (C-364): `V > sum k(X)` is gone. `V` is global and counts the job units' kills, and `temper.slice`, which holds them, is no comparison cgroup, so a kill that no counted root child shows is not host-oom by arithmetic; the
    /// journal line (a global kill) and a kill without a limit event in a counted cgroup are what still say it.
    @Test
    void row2VmstatBeyondTheCountedRootChildrenIsNotGlobalByArithmetic() {
        var counters = DeltaFixture.quiet().vmstat(3).root("user.slice", 1, 1);

        assertThat(of(counters, FAILED)).isEqualTo(WindowKills.OTHER);
    }

    @Test
    void row2AKillBesideTheDockerUnitInACgroupHoldingNoJobUnitReadsHostOom() {
        assertThat(of(DeltaFixture.quiet().beside(1), FAILED)).isEqualTo(WindowKills.HOST_OOM);
    }

    @Test
    void row2VmstatEqualToTheRootChildrenSumIsNotGlobal() {
        var counters = DeltaFixture.quiet().vmstat(2).root("temper.slice", 1, 1).root("user.slice", 1, 1);

        assertThat(of(counters, FAILED)).isEqualTo(WindowKills.OTHER);
    }

    @Test
    void row2MaskedLimitDeltaKGreaterThanDeltaOReadsHostOom() {
        var counters = DeltaFixture.quiet().vmstat(2).root("user.slice", 2, 1);

        assertThat(of(counters, FAILED)).isEqualTo(WindowKills.HOST_OOM);
    }

    @Test
    void row2ALimitEventWithoutAKillInACountedRootChildIsNotGlobal() {
        var counters = DeltaFixture.quiet().vmstat(1).root("user.slice", 0, 2);

        assertThat(of(counters, FAILED)).isEqualTo(WindowKills.OTHER);
    }

    @Test
    void row2KillsEqualToLimitEventsAtEveryRootChildIsNotGlobal() {
        var counters = DeltaFixture.quiet().vmstat(2).root("user.slice", 1, 1).root("system.slice", 1, 1);

        assertThat(of(counters, FAILED)).isEqualTo(WindowKills.OTHER);
    }

    @Test
    void row2AJournalLineAloneReadsHostOom() {
        assertThat(of(DeltaFixture.quiet().journalLine(), FAILED)).isEqualTo(WindowKills.HOST_OOM);
    }

    @Test
    void row2Cloudbb9UserSliceKThirteenOZeroFires() {
        assertThat(of(DeltaFixture.quiet().vmstat(13).root("user.slice", 13, 0), FAILED)).isEqualTo(WindowKills.HOST_OOM);
    }

    @Test
    void row2BigboyUserSliceKNinetySevenOZeroFires() {
        assertThat(of(DeltaFixture.quiet().vmstat(97).root("user.slice", 97, 0), FAILED)).isEqualTo(WindowKills.HOST_OOM);
    }

    @Test
    void row2PrecedesRow3AnOomExitBesideAGlobalKillReadsHostOom() {
        assertThat(of(DeltaFixture.quiet().vmstat(1).root("user.slice", 1, 0), OOM)).isEqualTo(WindowKills.HOST_OOM);
    }

    @Test
    void row3OomExitWithNoKernelKillInTheUnitReadsOomd() {
        assertThat(of(DeltaFixture.quiet(), OOM)).isEqualTo(WindowKills.OOMD);
    }

    @Test
    void row3NeedsAnOomExit() {
        assertThat(of(DeltaFixture.quiet(), FAILED)).isEqualTo(WindowKills.NONE);
    }

    @Test
    void row3DoesNotFireWhenTheUnitHadAKernelKill() {
        assertThat(of(DeltaFixture.quiet().own(1, 1).root("temper.slice", 1, 1).vmstat(1), OOM)).isEqualTo(WindowKills.OWN);
    }

    @Test
    void row4AKillInTheStandingDependenciesReadsStandingOom() {
        assertThat(of(DeltaFixture.quiet().dep(1).root("user.slice", 1, 1).vmstat(1), FAILED)).isEqualTo(WindowKills.STANDING_OOM);
    }

    @Test
    void row4PrecedesRow5() {
        assertThat(of(DeltaFixture.quiet().dep(1).queueLocal(1), FAILED)).isEqualTo(WindowKills.STANDING_OOM);
    }

    @Test
    void row5TemperSliceLocalOomReadsQueueOom() {
        assertThat(of(DeltaFixture.quiet().queueLocal(1).root("temper.slice", 1, 1).vmstat(1), FAILED)).isEqualTo(WindowKills.QUEUE_OOM);
    }

    /// `temper.slice` reaches its limit and the kernel kills inside this run: `oom` rises at the slice (the limit that was hit), `oom_kill` in the victim's cgroup, whose own `oom` stays 0.
    @Test
    void row5TheVictimOfANeighboursMemoryReadsQueueOomNeverOwn() {
        var victim = DeltaFixture.quiet().own(0, 1).queueLocal(1).vmstat(1);

        assertThat(of(victim, FAILED)).isEqualTo(WindowKills.QUEUE_OOM);
        assertThat(of(victim, OOM)).isEqualTo(WindowKills.QUEUE_OOM);
    }

    @Test
    void row6TheRunsOwnLimitReadsOwnAndAnOomExitIsItsOwnOutcome() {
        var counters = DeltaFixture.quiet().own(1, 1).root("temper.slice", 1, 1).vmstat(1);

        assertThat(of(counters, OOM)).isEqualTo(WindowKills.OWN);
        assertThat(of(counters, FAILED)).isEqualTo(WindowKills.OWN);
    }

    @Test
    void conservativeEdgeOwnOverrunBesideAQueueKillReadsLostNeverOwn() {
        var counters = DeltaFixture.quiet().own(1, 1).queueLocal(1).root("temper.slice", 2, 2).vmstat(2);

        assertThat(of(counters, OOM)).isEqualTo(WindowKills.QUEUE_OOM);
        assertThat(WindowKills.QUEUE_OOM.lostReason().isPresent()).isTrue();
    }

    @Test
    void conservativeEdgeOwnOverrunBesideAStandingKillReadsStandingOom() {
        var counters = DeltaFixture.quiet().own(1, 1).dep(1).root("temper.slice", 1, 1).root("user.slice", 1, 1).vmstat(2);

        assertThat(of(counters, OOM)).isEqualTo(WindowKills.STANDING_OOM);
    }

    @Test
    void row7AnotherLimitsKillLeavesTheRunsOwnOutcome() {
        var counters = DeltaFixture.quiet().vmstat(1).root("user.slice", 1, 1);

        assertThat(of(counters, FAILED)).isEqualTo(WindowKills.OTHER);
        assertThat(WindowKills.OTHER.lostReason().isPresent()).isFalse();
    }

    @Test
    void row7NoKillAnywhereReadsNone() {
        assertThat(of(DeltaFixture.quiet().root("user.slice", 0, 0), FAILED)).isEqualTo(WindowKills.NONE);
    }

    @Test
    void row7ALimitEventWithoutAKillAnywhereIsOtherNotNone() {
        assertThat(of(DeltaFixture.quiet().root("user.slice", 0, 1), FAILED)).isEqualTo(WindowKills.OTHER);
    }
}
