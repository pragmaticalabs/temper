package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S6-SPLIT G6: a control that is not green is `control-red`, decided before any mutant is built; it is neither an
/// INCOMPLETE nor a mutant outcome. A control that cannot show the expected classes ran is no baseline either (marked guess:
/// legacy bb-mutate refused it the same way, exit 2).
class ControlTest {
    private static final List<String> EXPECT = List.of("ATest", "BTest#lengthIsChecked");
    private static final Map<String, Integer> RAN = Map.of("org.x.ATest", 3, "org.x.BTest", 2);

    @Test
    void aGreenControlWithEveryExpectedClassRunningIsTheBaseline() {
        assertThat(Control.of(OwnRun.ownRun(0, RAN, List.of(), false), EXPECT)).isEqualTo(Control.GREEN);
    }

    @Test
    void aFailingTestcaseMakesTheControlRed() {
        assertThat(Control.of(OwnRun.ownRun(1, RAN, List.of("org.x.CTest#c"), false), EXPECT))
                .isEqualTo(Control.CONTROL_RED);
    }

    @Test
    void aFailedBuildWithNoTestFailureMakesTheControlRed() {
        assertThat(Control.of(OwnRun.ownRun(1, RAN, List.of(), false), EXPECT)).isEqualTo(Control.CONTROL_RED);
    }

    @Test
    void aCompileErrorMakesTheControlRed() {
        assertThat(Control.of(OwnRun.ownRun(1, Map.of(), List.of(), true), EXPECT)).isEqualTo(Control.CONTROL_RED);
    }

    @Test
    void aControlWhoseExpectedClassRanNoTestcaseIsRedNotABaseline() {
        assertThat(Control.of(OwnRun.ownRun(0, Map.of("org.x.ATest", 3), List.of(), false), EXPECT))
                .isEqualTo(Control.CONTROL_RED);
    }

    @Test
    void failuresWithAZeroExitCodeAreStillRed() {
        assertThat(Control.of(OwnRun.ownRun(0, RAN, List.of("org.x.ATest#a"), false), EXPECT))
                .isEqualTo(Control.CONTROL_RED);
    }

    @Test
    void aRedControlRecordsNoVerdictWhateverTheMutantsReadAndAGreenOneRecordsAll() {
        var rows = List.of(MutantRow.mutantRow("m1", MutantOutcome.RED),
                           MutantRow.mutantRow("m2", MutantOutcome.SURVIVED),
                           MutantRow.mutantRow("m3", MutantOutcome.KILLED_ELSEWHERE),
                           MutantRow.mutantRow("m4", MutantOutcome.TIMEOUT));

        assertThat(Control.CONTROL_RED.recordable(rows)).isEmpty();
        assertThat(Control.GREEN.recordable(rows)).isEqualTo(rows);
    }

    @Test
    void aRedControlLeavesEveryMutantWithoutAVerdictInTheRecord() {
        var rows = List.of(MutantRow.mutantRow("m1", MutantOutcome.RED), MutantRow.mutantRow("m2", MutantOutcome.SURVIVED));
        var block = MutateBlock.mutateBlock(Control.CONTROL_RED.recordable(rows)).unwrap();

        assertThat(block.rows()).isEmpty();
        assertThat(block.outcomeOf("m1").carriesVerdict()).isFalse();
        assertThat(block.outcomeOf("m2").carriesVerdict()).isFalse();
    }
}
