package org.pragmatica.temper.dist.gate;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.dist.gate.RowsLintTest.mutate;


/// S0 G3 (fix list F5, F6): the frozen generator's joins (gen-views.py `join_errors`, S-1, C-E1, R12-4, C-S1) over the byte copy of
/// `host-steps.rows`, and the stage-named rows derived from that same copy instead of kept as a second file. Every mutation is a copy
/// of the real step table or entry points with one thing broken; the anchor must be present, so a mutant never passes by touching
/// nothing.
class RowsJoinsTest {
    static final String ROWS = GateData.read("host-gates.rows");
    static final String ENTRY = GateData.read("entry-points.rows");
    static final String STEPS = GateData.read("host-steps.rows");

    static final String C1_STEP = "step: S0 | cloudbb-10 | 2 | ops/phase0/C1.sh | C1";

    @Test
    void theRealStepTable_joinsClean() {
        assertThat(RowsLint.joins(ROWS, STEPS, ENTRY)).isEmpty();
    }

    @Test
    void aRowStepAtTheFirstActItself_isRed() {
        assertThat(RowsLint.joins(ROWS, mutate(STEPS, C1_STEP, C1_STEP.replace("| 2 |", "| 1 |")), ENTRY)).anyMatch(e -> e.contains("at cloudbb-10's first act itself"));
    }

    @Test
    void aRowStepBeforeTheFirstActInItsStage_isRed() {
        assertThat(RowsLint.joins(ROWS, mutate(STEPS, C1_STEP, C1_STEP.replace("| 2 |", "| 0 |")), ENTRY)).anyMatch(e -> e.contains("before cloudbb-10's first act"));
    }

    @Test
    void aRowStepOnAHostBeforeItsFirstActStage_isRed() {
        assertThat(RowsLint.joins(ROWS, STEPS + "step: S0 | bigboy | - | x | read-drift\n", ENTRY)).anyMatch(e -> e.contains("a v1-era act, not a row (S-1)"));
    }

    @Test
    void aRowStepOnAHostOutsideTheRowsHosts_isRed() {
        assertThat(RowsLint.joins(ROWS, STEPS + "step: S8 | bigboy | - | x | C1\n", ENTRY)).anyMatch(e -> e.contains("outside row C1's hosts") && e.contains("(R12-4)"));
    }

    @Test
    void aTableVStepAfterTheFirstAct_isRed() {
        assertThat(RowsLint.joins(ROWS, STEPS + "step: S8 | cloudbb-10 | - | x | V1\n", ENTRY)).anyMatch(e -> e.contains("a Table V act after cloudbb-10's first act"));
    }

    @Test
    void aStepNamingNoRow_isRed() {
        assertThat(RowsLint.joins(ROWS, STEPS + "step: S8 | cloudbb-10 | - | x | nosuchrow\n", ENTRY)).anyMatch(e -> e.contains("names no row and no Table V id"));
    }

    @Test
    void aStepWithANumberOutsideTheFirstActStage_isRed() {
        assertThat(RowsLint.joins(ROWS, STEPS + "step: S2 | cloudbb-10 | 3 | x | C1\n", ENTRY)).anyMatch(e -> e.contains("outside cloudbb-10's first-act stage S0 (want -)"));
    }

    @Test
    void aStepWithoutANumberInTheFirstActStage_isRed() {
        assertThat(RowsLint.joins(ROWS, STEPS + "step: S0 | cloudbb-10 | - | x | C1\n", ENTRY)).anyMatch(e -> e.contains("is not a step number"));
    }

    @Test
    void anUnknownStageOrHostInAStep_isRed() {
        assertThat(RowsLint.joins(ROWS, STEPS + "step: S9 | cloudbb-10 | - | x | C1\n", ENTRY)).anyMatch(e -> e.contains("unknown stage"));
        assertThat(RowsLint.joins(ROWS, STEPS + "step: S8 | cloudbb-11 | - | x | C1\n", ENTRY)).anyMatch(e -> e.contains("unknown host"));
    }

    @Test
    void aMalformedStepLine_isRed() {
        assertThat(RowsLint.joins(ROWS, STEPS + "step: S8 | cloudbb-10 | - | x\n", ENTRY)).anyMatch(e -> e.contains("4 fields, want 5"));
        assertThat(RowsLint.joins(ROWS, STEPS + "what is this\n", ENTRY)).anyMatch(e -> e.contains("not a step line"));
    }

    @Test
    void noEntryPointThatRunsSteps_isRed() {
        assertThat(RowsLint.joins(ROWS, STEPS, ENTRY.replace("steps: yes", "steps: no"))).anyMatch(e -> e.contains("no uid-temper entry point runs steps") && e.contains("(C-E1)"));
    }

    @Test
    void noEntryPointThatMayReachTheGate_isRed() {
        assertThat(RowsLint.joins(ROWS, STEPS, mutate(ENTRY, "gate: yes", "gate: no").replace("gate: yes", "gate: no"))).anyMatch(e -> e.contains("may reach the gate") && e.contains("(C-E1)"));
    }

    @Test
    void aRowNoStepRuns_isRed() {
        assertThat(RowsLint.joins(ROWS, STEPS.replace("| C1\n", "| C1x\n"), ENTRY)).anyMatch(e -> e.startsWith("C1:") && e.contains("no step in host-steps.rows runs the row"));
    }

    // ---- F6: the stage-named rows come from the frozen step table ----
    @Test
    void theStageRows_areDerivedFromTheStepTable_notKeptAsASecondFile() {
        var lines = List.of(RowsLint.stageRowLines(STEPS).split("\n"));

        assertThat(GateData.class.getResource("stage-rows.txt")).isNull();
        assertThat(lines).hasSize(59);
        assertThat(lines.stream().filter(l -> l.startsWith("S0 ")).count()).isEqualTo(15);
        assertThat(lines.stream().filter(l -> l.startsWith("S2 ")).count()).isEqualTo(15);
        assertThat(lines.stream().filter(l -> l.startsWith("S3A ")).count()).isEqualTo(6);
        assertThat(lines.stream().filter(l -> l.startsWith("S6 ")).count()).isEqualTo(4);
        assertThat(lines.stream().filter(l -> l.startsWith("S8 ")).count()).isEqualTo(19);
        assertThat(lines).noneMatch(l -> l.matches("\\S+ V[0-9]+"));
        assertThat(RowsLint.stageRows(ROWS, RowsLint.stageRowLines(STEPS))).isEmpty();
    }

    @Test
    void aDriftedStepTable_movesTheStageRows() {
        var drifted = mutate(STEPS, C1_STEP, C1_STEP.replace("S0", "S5"));

        assertThat(RowsLint.stageRowLines(drifted)).isNotEqualTo(RowsLint.stageRowLines(STEPS));
        assertThat(RowsLint.stageRowLines(drifted)).contains("S5 C1");
    }
}
