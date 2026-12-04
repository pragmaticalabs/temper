package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.mutate.Bound.Reading;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;

import static org.assertj.core.api.Assertions.assertThat;

/// MU3 (D1290-1294): the outcome of one mutant from ITS OWN run. Credit needs each expected class with more than 0 testcases;
/// a class run only by a previous mutant is no credit.
class MutantOutcomesTest {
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
}
