package org.pragmatica.temper.v2.ops.soak;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// `soak-verdict` (soak-design 4): one RED test per HARD row. Each feeds it the baseline raw/ set with exactly that row broken
/// (`soak_raw.py <dir> <row>`), and demands `R<n> FAIL`, `VERDICT FAIL`, rc 1, and every OTHER hard row still PASS: a verdict that fails
/// everything, or the wrong row, is not a verdict. The all-pass set must give `VERDICT PASS`, rc 0, every row PASS (so a verdict that
/// can never pass is caught). SOFT rows fail loudly in their line but never move the verdict.
class SoakVerdictTest {
    static final Path VERDICT = SoakFixture.script("soak-verdict");
    static final List<String> HARD = List.of("R1", "R1b", "R2", "R3", "R4", "R5", "R6", "R9", "R10", "R11", "R12", "R13", "R14", "R15", "R16", "R19");

    /// R1 (median of quiet polls <= 10% of the period) is implied by R3 (p95 of all P2 polls <= 10%): slowing most quiet polls past R1's
    /// bound necessarily breaks R3's p95 too, so that one pair cannot be told apart by data; every other pair is.
    @TempDir
    Path dir;

    private SoakFixture.Result verdict(String broken) throws Exception {
        return SoakFixture.py(VERDICT, "--raw", SoakFixture.rawSet(dir, broken).toString());
    }

    private static String line(String out, String row) {
        return out.lines().filter(l -> l.startsWith(row + " ")).findFirst().orElse("<no line for " + row + ">");
    }

    @Test
    void theScriptIsInTheRepoAndExecutable() {
        assertThat(VERDICT).isRegularFile();
        assertThat(VERDICT.toFile().canExecute()).as("mode 0755").isTrue();
    }

    @Test
    void anAllPassSetPassesEveryRowAndTheVerdict() throws Exception {
        var r = verdict("");

        assertThat(r.err()).isEmpty();
        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).contains("VERDICT PASS");
        assertThat(r.out().lines().filter(l -> l.matches("R\\d+[a-z]* .*"))).hasSize(23).allMatch(l -> l.contains(" PASS "));
    }

    @ParameterizedTest
    @CsvSource({"R1,R1", "R1b,R1b", "R2,R2", "R3,R3", "R3out,R3", "R4,R4", "R4rss,R4", "R5,R5", "R6,R6", "R9,R9", "R10,R10", "R11,R11", "R12,R12", "R13,R13",
                "R14,R14", "R15,R15", "R16,R16", "R19,R19",
                // round 2 (C-V270-R1): each case sits just past one threshold or clause, so the mutant that loosens or drops it passes
                "R3p95,R3", "R4max,R4", "R5oom,R5", "R1under6k,R1", "R2p0,R2", "R10slow,R10", "R12held,R12", "R12peak,R12", "R13procs,R13",
                "R15late,R15", "R15subset,R15", "R4void,R4", "R5void,R5", "R6void,R6", "R4voidproc,R4"})
    void aBrokenHardRowPrintsFailForThatRowAndOnlyThatHardRow(String broken, String row) throws Exception {
        var r = verdict(broken);

        assertThat(line(r.out(), row)).as(r.out()).startsWith(row + " FAIL ");
        assertThat(r.out()).contains("VERDICT FAIL");
        assertThat(r.rc()).isEqualTo(1);
        for (var other : HARD) {
            if (!other.equals(row) && !(broken.equals("R1") && other.equals("R3"))) {
                assertThat(line(r.out(), other)).as("other hard row, break " + broken).startsWith(other + " PASS ");
            }
        }
    }

    /// R19 counts a ticket lost inside the outage window; the ticket is also lost for R9 (R19's set is a subset of R9's), so that pair cannot be
    /// told apart by data. R19 must still say it: a verdict that blames only R9 hides that the outage lost work.
    @Test
    void aTicketLostInsideTheOutageWindowFailsR19AndR9() throws Exception {
        var r = verdict("R19lost");

        assertThat(line(r.out(), "R19")).as(r.out()).startsWith("R19 FAIL ").contains("lost=1");
        assertThat(line(r.out(), "R9")).startsWith("R9 FAIL ");
        assertThat(r.rc()).isEqualTo(1);
    }

    /// F1: a sample of a dead subject is VOID. The agent's void sample in the first 15 min of P2 voids R2 (syscr windows) and R4 (peak rss, max, oom).
    @Test
    void aVoidAgentSampleInsideTheWindowFailsR2AndR4WithTheWordVoid() throws Exception {
        var r = verdict("R2void");

        assertThat(line(r.out(), "R2")).as(r.out()).startsWith("R2 FAIL ").contains("VOID");
        assertThat(line(r.out(), "R4")).startsWith("R4 FAIL ").contains("VOID");
        assertThat(r.out()).contains("VERDICT FAIL");
        assertThat(r.rc()).isEqualTo(1);
    }

    /// The deliberate agent kill (T+60 min) leaves the sampler on a dead pid for a while: void agent samples within the backoff ceiling after
    /// `agent_kill` are excused and counted, not a red. [guess] window = agent_kill .. +backoff_ceiling_s; settle: the rehearsal.
    @Test
    void voidAgentSamplesInsideTheDeliberateKillGapAreExcusedAndCounted() throws Exception {
        var r = verdict("VOIDkill");

        assertThat(line(r.out(), "R4")).as(r.out()).startsWith("R4 PASS ").containsPattern("void_excused=3");
        assertThat(r.out()).contains("VERDICT PASS");
        assertThat(r.rc()).isZero();
    }

    /// The excuse is bounded: a void agent sample at agent_kill + backoff_ceiling_s + 10 s is no longer the kill gap, so R4 fails naming VOID.
    @Test
    void aVoidAgentSampleBeyondTheKillGapCeilingIsNotExcused() throws Exception {
        var r = verdict("VOIDpastkill");

        assertThat(line(r.out(), "R4")).as(r.out()).startsWith("R4 FAIL ").contains("VOID");
        assertThat(r.out()).contains("VERDICT FAIL");
        assertThat(r.rc()).isEqualTo(1);
    }

    /// F4: R1b is HARD but no tool writes `aged_restart`; the operator does (design 6 step 7). Without it R1b fails and says whose job it is.
    @Test
    void aMissingAgedRestartEventFailsR1bAndNamesTheOperator() throws Exception {
        SoakFixture.rawSet(dir, "");
        var events = dir.resolve("events.tsv");

        Files.writeString(events, Files.readAllLines(events).stream().filter(l -> !l.contains("aged_restart")).collect(java.util.stream.Collectors.joining("\n", "", "\n")));
        var r = SoakFixture.py(VERDICT, "--raw", dir.toString());

        assertThat(line(r.out(), "R1b")).as(r.out()).startsWith("R1b FAIL ").contains("operator").contains("SOAK-RUNBOOK");
        assertThat(r.rc()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"R4g", "R7", "R8", "R14b", "R17", "R18", "R20"})
    void aBrokenSoftRowPrintsFailButTheVerdictStillPasses(String row) throws Exception {
        var r = verdict(row);

        assertThat(line(r.out(), row)).as(r.out()).startsWith(row + " FAIL ");
        assertThat(r.out()).contains("VERDICT PASS");
        assertThat(r.rc()).isZero();
        for (var hard : HARD) {
            assertThat(line(r.out(), hard)).startsWith(hard + " PASS ");
        }
    }

    /// strace slows every poll it traces (R3 is HARD), so polls overlapping a window of `strace-windows.txt` are excluded, and the count is in the
    /// line. The control is R3out (a parameterised case above): the SAME slow polls placed outside every window fail R3, and only R3.
    @Test
    void slowPollsInsideAStraceWindowAreExcludedAndCounted() throws Exception {
        var r = verdict("R3in");
        var r3 = line(r.out(), "R3");

        assertThat(r3).as(r.out()).startsWith("R3 PASS ").containsPattern("excluded=[1-9]");
        assertThat(r.out()).contains("VERDICT PASS");
        assertThat(r.rc()).isZero();
    }

    @Test
    void anAbortMarkerEndsTheSoakWithAbortedAndRc3() throws Exception {
        SoakFixture.rawSet(dir, "");
        Files.writeString(dir.resolve("abort.txt"), "disk exceeds 90%\n");
        var r = SoakFixture.py(VERDICT, "--raw", dir.toString());

        assertThat(r.out()).contains("VERDICT ABORTED").contains("disk exceeds 90%");
        assertThat(r.rc()).isEqualTo(3);
    }

    @Test
    void aMissingRawFileIsAFailedRowNotACrashOrAPass() throws Exception {
        SoakFixture.rawSet(dir, "");
        Files.delete(dir.resolve("results.tsv"));
        var r = SoakFixture.py(VERDICT, "--raw", dir.toString());

        assertThat(line(r.out(), "R9")).startsWith("R9 FAIL ");
        assertThat(r.out()).contains("VERDICT FAIL");
        assertThat(r.rc()).isEqualTo(1);
    }
}
