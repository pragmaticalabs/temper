package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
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
    private static final String COMPILER = "[ERROR] /w/src/A.java:[3,9] cannot find symbol";
    private static final String MAVEN = "[ERROR] Failed to execute goal on project m: Could not resolve dependencies";
    private static final BuildLog EMPTY = () -> BuildLog.LogErrors.logErrors(Option.none(), Option.none());
    private static final BuildLog LOGGED = () -> BuildLog.LogErrors.logErrors(Option.some(COMPILER), Option.some(MAVEN));
    private static final BuildLog ONLY_MAVEN = () -> BuildLog.LogErrors.logErrors(Option.none(), Option.some(MAVEN));

    private static BuildLog unreadable() {
        return () -> {
            throw new AssertionError("the log is read only when the build itself failed");
        };
    }

    @Test
    void aGreenControlWithEveryExpectedClassRunningIsTheBaseline() {
        assertThat(Control.of(OwnRun.ownRun(0, RAN, List.of(), false), EXPECT, unreadable())).isEqualTo(Control.GREEN);
    }

    @Test
    void aFailingTestcaseIsTheFailuresLegAndNamesTheTestcase() {
        var control = Control.of(OwnRun.ownRun(1, RAN, List.of("org.x.CTest#c"), false), EXPECT, unreadable());

        assertThat(control).isEqualTo(Control.Failures.failures(List.of("org.x.CTest#c")));
        assertThat(control.cause()).isEqualTo(Option.some("control-failures; org.x.CTest#c"));
    }

    @Test
    void aFailedBuildWithNoTestFailureAndNoCompilerErrorIsTheNotBuiltLegAndQuotesTheFirstMavenError() {
        var control = Control.of(OwnRun.ownRun(1, RAN, List.of(), false), EXPECT, ONLY_MAVEN);

        assertThat(control).isEqualTo(Control.NotBuilt.notBuilt(MAVEN));
        assertThat(control.cause()).isEqualTo(Option.some("control-not-built; " + MAVEN));
    }

    @Test
    void aFailedBuildWhoseLogHoldsNoErrorLineIsStillNotBuiltAndSaysThereIsNoQuote() {
        assertThat(Control.of(OwnRun.ownRun(1, RAN, List.of(), false), EXPECT, EMPTY).cause())
                .isEqualTo(Option.some("control-not-built; " + Control.NO_QUOTE));
    }

    @Test
    void aCompilerErrorInTheLogIsTheCompileLegAndQuotesTheCompilersFirstError() {
        var control = Control.of(OwnRun.ownRun(1, Map.of(), List.of(), false), EXPECT, LOGGED);

        assertThat(control).isEqualTo(Control.Compile.compile(COMPILER));
        assertThat(control.cause()).isEqualTo(Option.some("control-compile; " + COMPILER));
    }

    @Test
    void aRunFlaggedAsACompileErrorIsTheCompileLegEvenWhenTheLogQuotesOnlyMaven() {
        assertThat(Control.of(OwnRun.ownRun(1, Map.of(), List.of(), true), EXPECT, ONLY_MAVEN)).isEqualTo(Control.Compile.compile(MAVEN));
    }

    @Test
    void aGreenBuildWhoseExpectedClassRanNoTestcaseIsTheUncreditedLegAndNamesTheClass() {
        var control = Control.of(OwnRun.ownRun(0, Map.of("org.x.ATest", 3), List.of(), false), EXPECT, unreadable());

        assertThat(control).isEqualTo(Control.Uncredited.uncredited(List.of("BTest")));
        assertThat(control.cause()).isEqualTo(Option.some("control-uncredited; BTest"));
    }

    @Test
    void failuresWithAZeroExitCodeAreTheFailuresLegToo() {
        assertThat(Control.of(OwnRun.ownRun(0, RAN, List.of("org.x.ATest#a"), false), EXPECT, unreadable()))
                .isEqualTo(Control.Failures.failures(List.of("org.x.ATest#a")));
    }

    @Test
    void noLegIsEverNamedProductAndEveryRedLegIsNamedByTheCauseTableLabelItsReasonStartsWith() {
        var legs = List.of(Control.NotBuilt.notBuilt("e"),
                           Control.Compile.compile("e"),
                           Control.Failures.failures(List.of("c#m")),
                           Control.Uncredited.uncredited(List.of("C")));

        assertThat(legs.stream().map(leg -> leg.cause().unwrap())).allSatisfy(cause -> assertThat(cause).doesNotStartWith("product"));
        assertThat(legs.stream().map(leg -> leg.cause().unwrap().split("; ")[0])).containsExactly("control-not-built",
                                                                                                  "control-compile",
                                                                                                  "control-failures",
                                                                                                  "control-uncredited");
    }

    @Test
    void aGreenControlHasNoCause() {
        assertThat(Control.GREEN.cause()).isEqualTo(Option.none());
    }

    @Test
    void aRedControlRecordsNoVerdictWhateverTheMutantsReadAndAGreenOneRecordsAll() {
        var rows = List.of(MutantRow.mutantRow("m1", MutantOutcome.RED),
                           MutantRow.mutantRow("m2", MutantOutcome.SURVIVED),
                           MutantRow.mutantRow("m3", MutantOutcome.KILLED_ELSEWHERE),
                           MutantRow.mutantRow("m4", MutantOutcome.TIMEOUT));

        assertThat(Control.Failures.failures(List.of("c#m")).recordable(rows)).isEmpty();
        assertThat(Control.GREEN.recordable(rows)).isEqualTo(rows);
    }

    @Test
    void aRedControlLeavesEveryMutantWithoutAVerdictInTheRecord() {
        var rows = List.of(MutantRow.mutantRow("m1", MutantOutcome.RED), MutantRow.mutantRow("m2", MutantOutcome.SURVIVED));
        var block = MutateBlock.mutateBlock(Control.Uncredited.uncredited(List.of("C")).recordable(rows)).unwrap();

        assertThat(block.rows()).isEmpty();
        assertThat(block.outcomeOf("m1").carriesVerdict()).isFalse();
        assertThat(block.outcomeOf("m2").carriesVerdict()).isFalse();
    }
}
