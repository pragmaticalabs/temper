package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// D835-838, D867 and S137: the kernel journal's `Out of memory: Killed process` line may only add a `LOST`; it never removes
/// one, and a journal that cannot be read, or whose kill line fits no shape, is a failure (the unreadable alarm), never "no line".
class JournalOnlyAddsLostTest {
    private static final Exit FAILED = Exit.Exited.exited(1);
    private static final List<String> OWN = List.of("temper.slice/temper-job-7.service");
    private static final String GLOBAL_LINE = "Out of memory: Killed process 4242 (java) total-vm:1kB\n";
    private static final String MEMCG_LINE = "Memory cgroup out of memory: Killed process 4242 (java) total-vm:1kB\n";

    private static WindowFixture host(Path root) {
        return WindowFixture.under(root)
                            .vmstat(10)
                            .root("user.slice", 4, 4)
                            .root("temper.slice", 1, 1)
                            .queueLocal(0)
                            .dockerQuiet()
                            .own(OWN.getFirst(),
                                 0,
                                 0);
    }

    @Test
    void aGlobalKillLineWithQuietCountersAddsHostOom(@TempDir Path root) {
        var fixture = host(root).journal("-- kernel --\n" + GLOBAL_LINE);
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).unwrap().kills()).isEqualTo(WindowKills.HOST_OOM);
    }

    @Test
    void aMemcgKillLineIsNotAGlobalKill(@TempDir Path root) {
        var fixture = host(root).journal(MEMCG_LINE);
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).unwrap().kills()).isEqualTo(WindowKills.NONE);
    }

    @Test
    void aJournalWithoutTheLineDoesNotRemoveALostTheCountersGave(@TempDir Path root) {
        var fixture = host(root).journal("");
        var baseline = fixture.reader().baseline().unwrap();

        fixture.queueLocal(1);
        assertThat(fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).unwrap().kills()).isEqualTo(WindowKills.QUEUE_OOM);
    }

    @Test
    void theLineBesideAnOwnLimitKillAddsHostOomTieBreakNeverRemovesIt(@TempDir Path root) {
        var fixture = host(root).journal(GLOBAL_LINE);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.own(OWN.getFirst(), 1, 1);
        assertThat(fixture.reader().close(baseline, fixture.ownOf(OWN), Exit.Oom.oom()).unwrap().kills()).isEqualTo(WindowKills.HOST_OOM);
    }

    @Test
    void aJournalThatCannotBeRunIsAFailureNeverNoKillLine(@TempDir Path root) {
        var fixture = host(root).journalFails();
        var baseline = fixture.reader().baseline().unwrap();

        fixture.queueLocal(1);
        assertThat(fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).isFailure()).isTrue();
    }

    @Test
    void aJournalReaderThatExitsNonZeroIsAFailureEvenWhenItPrintsTheText(@TempDir Path root) {
        var fixture = host(root).journalExit(1, GLOBAL_LINE);
        var baseline = fixture.reader().baseline().unwrap();
        var closed = fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED);

        assertThat(closed.isFailure()).isTrue();
        assertThat(message(closed)).contains("journalctl").contains("exit 1");
    }

    @Test
    void aJournalReaderThatExitsNonZeroWithoutTheLineIsAFailureToo(@TempDir Path root) {
        var fixture = host(root).journalExit(1, "Hint: insufficient permissions\n");
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).isFailure()).isTrue();
    }

    @Test
    void theKillLineIsMatchedAsAGrammarShapeNotAsASubstring(@TempDir Path root) {
        var fixture = host(root).journal("note: " + GLOBAL_LINE + "x Out of memory: Killed process 4242 (java)\n");
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).unwrap().kills()).isEqualTo(WindowKills.NONE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Out of memory: Killed process\n", "Out of memory: Killed process java (java) total-vm:1kB\n", "Out of memory: Killed process 4242\n", "Out of memory: Killed process 4242 java\n", "Out of memory: Killed process -5 (java)\n", GLOBAL_LINE
                                                                                                                                                                                                                                                           + "Out of memory: Killed process 4242 (java"})
    void aKillLineThatFitsNoShapeIsAFailureNeverNoKillLine(String text, @TempDir Path root) {
        var fixture = host(root).journal(text);
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).isFailure()).as("journal text " + text).isTrue();
    }

    private static String message(Result<?> result) {
        return result.fold(Cause::message, _ -> "");
    }

    @Test
    void theJournalIsReadSinceTheBaselineInstantInUtc(@TempDir Path root) {
        var fixture = host(root).journal("");
        var baseline = fixture.reader().baseline().unwrap();

        fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).unwrap();
        assertThat(fixture.journalCalls()).hasSize(1);
        assertThat(fixture.journalCalls().getFirst()).containsSubsequence("--since", "2026-12-03 10:00:00 UTC");
    }
}
