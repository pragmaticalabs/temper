package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.mutate.Bound.Reading;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;

import static org.assertj.core.api.Assertions.assertThat;

/// MU3 (D1290-1294): the outcome of one mutant from ITS OWN run. Credit needs each expected class with more than 0 testcases;
/// a class run only by a previous mutant is no credit.
class MutantOutcomesTest {
    private static final BuildLog NO_LOG = () -> BuildLog.LogErrors.logErrors(Option.none(), Option.none());
    private static final List<String> EXPECT = List.of("ATest", "BTest#lengthIsChecked");
    private static final Map<String, Integer> RAN = Map.of("org.x.ATest", 3, "org.x.BTest", 2);

    private static OwnRun run(int rc, Map<String, Integer> ran, List<String> failures) {
        return OwnRun.ownRun(rc, ran, failures, false);
    }

    private static MutantOutcome of(OwnRun run) {
        return MutantOutcomes.classify(run, EXPECT, false, Reading.WITHIN);
    }

    @Test
    void aFailureInAnExpectedClassIsRed() {
        assertThat(of(run(1, RAN, List.of("org.x.ATest#boom")))).isEqualTo(MutantOutcome.RED);
    }

    @Test
    void aFailureNamedByClassAndMethodIsRedOnlyForThatMethod() {
        assertThat(of(run(1, RAN, List.of("org.x.BTest#lengthIsChecked")))).isEqualTo(MutantOutcome.RED);
        assertThat(of(run(1, RAN, List.of("org.x.BTest#other")))).isEqualTo(MutantOutcome.KILLED_ELSEWHERE);
    }

    @Test
    void failuresOutsideTheExpectListAreKilledElsewhereNeverSurvived() {
        assertThat(of(run(1, RAN, List.of("org.x.CTest#c")))).isEqualTo(MutantOutcome.KILLED_ELSEWHERE);
    }

    @Test
    void aSimilarClassNameIsNotTheExpectedClass() {
        assertThat(of(run(1, RAN, List.of("org.x.XATest#a")))).isEqualTo(MutantOutcome.KILLED_ELSEWHERE);
    }

    @Test
    void aGreenOwnRunWithEveryExpectedClassRunningSurvived() {
        assertThat(of(run(0, RAN, List.of()))).isEqualTo(MutantOutcome.SURVIVED);
    }

    @Test
    void aClassThatRanNoTestcaseIsNoCreditSoNeverSurvived() {
        assertThat(of(run(0, Map.of("org.x.ATest", 3, "org.x.BTest", 0), List.of()))).isEqualTo(MutantOutcome.NOT_RUN);
        assertThat(of(run(0, Map.of("org.x.ATest", 3), List.of()))).isEqualTo(MutantOutcome.NOT_RUN);
    }

    @Test
    void anEmptyExpectListCreditsNothing() {
        assertThat(MutantOutcomes.classify(run(0, RAN, List.of()), List.of(), false, Reading.WITHIN))
                .isEqualTo(MutantOutcome.NOT_RUN);
    }

    @Test
    void failuresWithoutCreditAreNotRedEither() {
        assertThat(of(run(1, Map.of("org.x.CTest", 1), List.of("org.x.ATest#a")))).isEqualTo(MutantOutcome.NOT_RUN);
    }

    @Test
    void aFailedBuildWithNoTestFailureIsBuildFailNeverSurvived() {
        assertThat(of(run(1, RAN, List.of()))).isEqualTo(MutantOutcome.BUILD_FAIL);
        assertThat(of(run(1, Map.of(), List.of()))).isEqualTo(MutantOutcome.BUILD_FAIL);
    }

    @Test
    void aCompileErrorHasItsOwnOutcome() {
        assertThat(of(OwnRun.ownRun(1, Map.of(), List.of(), true))).isEqualTo(MutantOutcome.COMPILE_ERROR);
    }

    @Test
    void anOomIsOomWhateverTheBuildSaidAndCarriesNoVerdict() {
        var outcome = MutantOutcomes.classify(run(0, RAN, List.of()), EXPECT, true, Reading.WITHIN);

        assertThat(outcome).isEqualTo(MutantOutcome.OOM);
        assertThat(outcome.carriesVerdict()).isFalse();
        assertThat(MutantOutcomes.classify(run(1, RAN, List.of("org.x.ATest#a")), EXPECT, true, Reading.WITHIN))
                .isEqualTo(MutantOutcome.OOM);
    }

    @Test
    void anOomIsOomEvenWhenTheBoundReadingIsATimeout() {
        assertThat(MutantOutcomes.classify(run(0, RAN, List.of()), EXPECT, true, Reading.TIMEOUT))
                .isEqualTo(MutantOutcome.OOM);
        assertThat(MutantOutcomes.classify(run(0, RAN, List.of()), EXPECT, true, Reading.TIMEOUT_WALL))
                .isEqualTo(MutantOutcome.OOM);
    }

    @Test
    void theBoundDecidesBeforeTheTests() {
        assertThat(MutantOutcomes.classify(run(0, RAN, List.of()), EXPECT, false, Reading.TIMEOUT))
                .isEqualTo(MutantOutcome.TIMEOUT);
        assertThat(MutantOutcomes.classify(run(0, RAN, List.of()), EXPECT, false, Reading.TIMEOUT_WALL))
                .isEqualTo(MutantOutcome.TIMEOUT_WALL);
    }

    /// F1: one spelling for both sides. The id of a failing testcase is `classname#name` exactly as the surefire XML writes it
    /// (S4's ReportScan, feat/v2-s4 .../report/ReportScan.java:87): `$Nested` and a parameterised `m(int)[2]` stay in it.
    @Test
    void aKillInANestedClassOfAnExpectedClassIsRed() {
        var ran = Map.of("org.x.ATest$Nested", 2);

        assertThat(MutantOutcomes.classify(run(1, ran, List.of("org.x.ATest$Nested#boom")), List.of("ATest"), false, Reading.WITHIN))
                .isEqualTo(MutantOutcome.RED);
    }

    @Test
    void anExpectedClassWhoseTestsAreAllNestedIsCreditedSoItSurvivesNeverNotRun() {
        var ran = Map.of("org.x.ATest$Nested", 2, "org.x.ATest$Other", 1);

        assertThat(MutantOutcomes.classify(run(0, ran, List.of()), List.of("ATest"), false, Reading.WITHIN))
                .isEqualTo(MutantOutcome.SURVIVED);
    }

    @Test
    void aNestedClassIsExpectedByItsOwnSpellingAndNotByItsOuterOrASibling() {
        var ran = Map.of("org.x.Outer$Inner", 2, "org.x.Outer$Other", 1);
        var expect = List.of("Outer$Inner#m");

        assertThat(MutantOutcomes.classify(run(1, ran, List.of("org.x.Outer$Inner#m")), expect, false, Reading.WITHIN))
                .isEqualTo(MutantOutcome.RED);
        assertThat(MutantOutcomes.classify(run(1, ran, List.of("org.x.Outer$Other#m")), expect, false, Reading.WITHIN))
                .isEqualTo(MutantOutcome.KILLED_ELSEWHERE);
        assertThat(MutantOutcomes.classify(run(1, ran, List.of("org.x.Outer#m")), expect, false, Reading.WITHIN))
                .isEqualTo(MutantOutcome.KILLED_ELSEWHERE);
    }

    /// C-457-2: one `covers` for both legs; a method entry covers its own class and the classes nested in it, not a sibling or a longer name.
    @ParameterizedTest(name = "{0} entry, ran {1}, failed {2}: {3}")
    @CsvSource(delimiter = '|',
               textBlock = """
                           Outer#m | a.b.Outer$Nested | a.b.Outer$Nested#m | RED
                           Outer#m | a.b.Outer        | a.b.Outer#m        | RED
                           Outer#m | a.b.Outer$Nested | a.b.Other$Nested#m | KILLED_ELSEWHERE
                           Outer#m | a.b.OuterX       | a.b.OuterX#m       | NOT_RUN
                           Outer#m | a.b.OuterX$Nested| a.b.OuterX$Nested#m| NOT_RUN
                           a.b.Outer#m | a.b.Outer$Nested | a.b.Outer$Nested#m | RED
                           a.b.Outer#m | a.b.Outer$Nested | a.b.Other$Nested#m | KILLED_ELSEWHERE
                           a.b.Outer$Nested#m | a.b.Outer$Nested | a.b.Outer$Nested#m | RED
                           """)
    void aMethodEntryCoversItsClassAndTheOnesNestedInItInTheCreditAndTheKill(String entry, String ranClass, String failure, MutantOutcome expected) {
        assertThat(MutantOutcomes.classify(run(1, Map.of(ranClass, 2), List.of(failure)), List.of(entry), false, Reading.WITHIN))
                .isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} entry, ran {1}: control credit {2}")
    @CsvSource(delimiter = '|',
               textBlock = """
                           Outer#m | a.b.Outer$Nested | true
                           Outer#m | a.b.Outer        | true
                           a.b.Outer#m | a.b.Outer$Nested | true
                           Outer#m | a.b.Other$Nested | false
                           Outer#m | a.b.OuterX       | false
                           Outer#m | a.b.OuterX$Nested| false
                           """)
    void aMethodEntryCreditsTheControlThroughItsNestedClassesOnly(String entry, String ranClass, boolean credited) {
        assertThat(Control.of(run(0, Map.of(ranClass, 2), List.of()), List.of(entry), NO_LOG) == Control.GREEN).isEqualTo(credited);
    }

    @Test
    void aParameterisedTestIsExpectedByTheNameTheReportSpellsAndNoOther() {
        var ran = Map.of("org.x.TTest", 4);
        var expect = List.of("TTest#m(int)[2]");

        assertThat(MutantOutcomes.classify(run(1, ran, List.of("org.x.TTest#m(int)[2]")), expect, false, Reading.WITHIN))
                .isEqualTo(MutantOutcome.RED);
        assertThat(MutantOutcomes.classify(run(1, ran, List.of("org.x.TTest#m(int)[3]")), expect, false, Reading.WITHIN))
                .isEqualTo(MutantOutcome.KILLED_ELSEWHERE);
        assertThat(MutantOutcomes.classify(run(1, ran, List.of("org.x.TTest#m")), expect, false, Reading.WITHIN))
                .isEqualTo(MutantOutcome.KILLED_ELSEWHERE);
    }

    @Test
    void aClassNameThatMerelyStartsLikeTheExpectedClassIsNeitherCreditNorNested() {
        assertThat(MutantOutcomes.classify(run(1, Map.of("org.x.ATestHelper", 2), List.of("org.x.ATestHelper#a")),
                                           List.of("ATest"),
                                           false,
                                           Reading.WITHIN)).isEqualTo(MutantOutcome.NOT_RUN);
        assertThat(MutantOutcomes.classify(run(1, RAN, List.of("org.x.ATestHelper$In#a")), EXPECT, false, Reading.WITHIN))
                .isEqualTo(MutantOutcome.KILLED_ELSEWHERE);
    }

    @Test
    void aControlWhoseTestsAreAllNestedIsAGreenBaseline() {
        assertThat(Control.of(run(0, Map.of("org.x.ATest$Nested", 2), List.of()), List.of("ATest"), NO_LOG)).isEqualTo(Control.GREEN);
    }

    /// F2: Maven run with `maven.test.failure.ignore` exits 0 with failures in the XML; the failures decide, not the exit code.
    @Test
    void aBuildThatExitedZeroWithFailuresInTheReportsIsRedOrKilledElsewhereNeverSurvived() {
        assertThat(of(run(0, RAN, List.of("org.x.ATest#boom")))).isEqualTo(MutantOutcome.RED);
        assertThat(of(run(0, RAN, List.of("org.x.CTest#c")))).isEqualTo(MutantOutcome.KILLED_ELSEWHERE);
    }

    @Test
    void theWallTimeoutCarriesNoVerdictAndTheCpuTimeoutDoes() {
        assertThat(MutantOutcomes.classify(run(0, RAN, List.of()), EXPECT, false, Reading.TIMEOUT_WALL).carriesVerdict())
                .isFalse();
        assertThat(MutantOutcomes.classify(run(0, RAN, List.of()), EXPECT, false, Reading.TIMEOUT).carriesVerdict())
                .isTrue();
        assertThat(MutantOutcomes.classify(run(1, RAN, List.of("org.x.ATest#a")), EXPECT, false, Reading.TIMEOUT_WALL))
                .isEqualTo(MutantOutcome.TIMEOUT_WALL);
    }

    @Test
    void aFailureInTheClassOfASpelledEntryButNotItsMethodNamesTheNearMiss() {
        var run = run(1, RAN, List.of("org.x.BTest#m(String)"));

        assertThat(MutantOutcomes.nearMiss(run, List.of("BTest#m(Path)")).fold(() -> "none", text -> text))
                .isEqualTo("expected BTest#m(Path); failed org.x.BTest#m(String)");
    }

    @Test
    void noNearMissWhenTheFailureIsInAnotherClassOrTheEntryCoversIt() {
        assertThat(MutantOutcomes.nearMiss(run(1, RAN, List.of("org.x.CTest#m(String)")), List.of("BTest#m(Path)")).isPresent()).isFalse();
        assertThat(MutantOutcomes.nearMiss(run(1, RAN, List.of("org.x.BTest#m(Path)[2]")), List.of("BTest#m")).isPresent()).isFalse();
        assertThat(MutantOutcomes.nearMiss(run(1, RAN, List.of("org.x.BTest#other")), List.of("BTest")).isPresent()).isFalse();
    }

    @Test
    void aBareExpectedMethodMakesAParameterisedKillRed() {
        var failing = run(1, RAN, List.of("org.x.BTest#lengthIsChecked(Path)", "org.x.BTest#lengthIsChecked(String, String)[3]"));

        assertThat(of(failing)).isEqualTo(MutantOutcome.RED);
    }
}
