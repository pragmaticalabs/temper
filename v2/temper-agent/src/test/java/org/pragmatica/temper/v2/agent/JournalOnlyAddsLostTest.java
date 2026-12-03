package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import static org.assertj.core.api.Assertions.assertThat;

/// D835-838, D867 and S137: the kernel journal's `Out of memory: Killed process` line may only add a `LOST`; it never removes
/// one, and a journal that cannot be read changes nothing (the counters carry the proof).
class JournalOnlyAddsLostTest {
    private static final Exit FAILED = Exit.Exited.exited(1);
    private static final List<String> OWN = List.of("temper.slice/temper-job-7.service");
    private static final String GLOBAL_LINE = "Out of memory: Killed process 4242 (java) total-vm:1kB\n";
    private static final String MEMCG_LINE = "Memory cgroup out of memory: Killed process 4242 (java) total-vm:1kB\n";

    private static WindowFixture host(Path root) {
        return WindowFixture.under(root).vmstat(10).root("user.slice", 4, 4).root("temper.slice", 1, 1).queueLocal(0)
                            .dockerQuiet().own(OWN.getFirst(), 0, 0);
    }

    @Test
    void aGlobalKillLineWithQuietCountersAddsHostOom(@TempDir Path root) {
        var fixture = host(root).journal("-- kernel --\n" + GLOBAL_LINE);
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(fixture.reader().close(baseline, OWN, FAILED).unwrap().kills()).isEqualTo(WindowKills.HOST_OOM);
    }

    @Test
    void aMemcgKillLineIsNotAGlobalKill(@TempDir Path root) {
        var fixture = host(root).journal(MEMCG_LINE);
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(fixture.reader().close(baseline, OWN, FAILED).unwrap().kills()).isEqualTo(WindowKills.NONE);
    }

    @Test
    void aJournalWithoutTheLineDoesNotRemoveALostTheCountersGave(@TempDir Path root) {
        var fixture = host(root).journal("");
        var baseline = fixture.reader().baseline().unwrap();

        fixture.queueLocal(1);
        assertThat(fixture.reader().close(baseline, OWN, FAILED).unwrap().kills()).isEqualTo(WindowKills.QUEUE_OOM);
    }

    @Test
    void theLineBesideAnOwnLimitKillAddsHostOomTieBreakNeverRemovesIt(@TempDir Path root) {
        var fixture = host(root).journal(GLOBAL_LINE);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.own(OWN.getFirst(), 1, 1);
        assertThat(fixture.reader().close(baseline, OWN, Exit.Oom.oom()).unwrap().kills()).isEqualTo(WindowKills.HOST_OOM);
    }

    @Test
    void anUnreadableJournalLeavesTheCountersVerdictAlone(@TempDir Path root) {
        var fixture = host(root).journalFails();
        var baseline = fixture.reader().baseline().unwrap();

        fixture.queueLocal(1);
        assertThat(fixture.reader().close(baseline, OWN, FAILED).unwrap().kills()).isEqualTo(WindowKills.QUEUE_OOM);
    }

    @Test
    void aJournalReaderThatExitsNonZeroIsNoEvidenceEvenWhenItPrintsTheText(@TempDir Path root) {
        var fixture = host(root).journalExit(1, GLOBAL_LINE);
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(fixture.reader().close(baseline, OWN, FAILED).unwrap().kills()).isEqualTo(WindowKills.NONE);
    }

    @Test
    void theJournalIsReadSinceTheBaselineInstantInUtc(@TempDir Path root) {
        var fixture = host(root).journal("");
        var baseline = fixture.reader().baseline().unwrap();

        fixture.reader().close(baseline, OWN, FAILED).unwrap();

        assertThat(fixture.journalCalls()).hasSize(1);
        assertThat(fixture.journalCalls().getFirst()).containsSubsequence("--since", "2026-12-03 10:00:00 UTC");
    }
}
