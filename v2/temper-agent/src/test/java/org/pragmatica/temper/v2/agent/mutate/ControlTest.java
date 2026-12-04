package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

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
}
