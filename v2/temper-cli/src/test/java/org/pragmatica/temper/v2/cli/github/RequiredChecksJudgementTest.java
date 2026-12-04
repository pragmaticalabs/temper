package org.pragmatica.temper.v2.cli.github;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;

/// The pure judgement of the required checks at one sha (G6, D:1393): a missing run is pending, only `success` is green, the newest run per
/// name decides, and an empty required list is NOT a vacuous green.
class RequiredChecksJudgementTest {
    private static final String T0 = "2026-12-04T10:00:00Z";
    private static final String T1 = "2026-12-04T10:05:00Z";

    private static CheckRun done(String name, String conclusion, String startedAt) {
        return CheckRun.checkRun(name, "completed", Option.some(conclusion), at(startedAt), at(startedAt));
    }

    private static CheckRun running(String name, String startedAt) {
        return CheckRun.checkRun(name, "in_progress", Option.none(), at(startedAt), Option.none());
    }

    private static Option<UtcInstant> at(String text) {
        return Option.some(UtcInstant.utcInstant(text).unwrap());
    }

    @Test
    void emptyRequiredRead_isNoneRequired_neverGreen() {
        assertThat(RequiredChecks.judged(List.of(), List.of(done("build", "success", T0)))).isEqualTo(new RequiredChecks.NoneRequired());
        assertThat(RequiredChecks.judged(List.of(), List.of())).isEqualTo(new RequiredChecks.NoneRequired());
    }

    @Test
    void everyRequiredSuccess_isGreen() {
        assertThat(RequiredChecks.judged(List.of("build", "test"), List.of(done("build", "success", T0), done("test", "success", T0))))
            .isEqualTo(new RequiredChecks.Green(2));
    }

    @Test
    void requiredNameWithNoRun_isPending() {
        assertThat(RequiredChecks.judged(List.of("build", "test"), List.of(done("build", "success", T0))))
            .isEqualTo(new RequiredChecks.Pending(List.of("test")));
    }

    @Test
    void requiredRunNotCompleted_isPending() {
        assertThat(RequiredChecks.judged(List.of("build"), List.of(running("build", T0)))).isEqualTo(new RequiredChecks.Pending(List.of("build")));
    }

    @Test
    void failedRequired_isRedNamingTheConclusion() {
        assertThat(RequiredChecks.judged(List.of("build"), List.of(done("build", "failure", T0)))).isEqualTo(new RequiredChecks.Red(List.of("build:failure")));
    }

    @Test
    void neutralAndSkippedRequired_areRed_notGreen() {
        assertThat(RequiredChecks.judged(List.of("a", "b"), List.of(done("a", "neutral", T0), done("b", "skipped", T0))))
            .isEqualTo(new RequiredChecks.Red(List.of("a:neutral", "b:skipped")));
    }

    @Test
    void newerRedRerun_beatsOlderGreen() {
        assertThat(RequiredChecks.judged(List.of("build"), List.of(done("build", "success", T0), done("build", "failure", T1))))
            .isEqualTo(new RequiredChecks.Red(List.of("build:failure")));
    }

    @Test
    void newerGreenRerun_beatsOlderRed() {
        assertThat(RequiredChecks.judged(List.of("build"), List.of(done("build", "failure", T0), done("build", "success", T1))))
            .isEqualTo(new RequiredChecks.Green(1));
    }

    @Test
    void newerUnfinishedRerun_beatsOlderGreen() {
        assertThat(RequiredChecks.judged(List.of("build"), List.of(done("build", "success", T0), running("build", T1))))
            .isEqualTo(new RequiredChecks.Pending(List.of("build")));
    }

    @Test
    void redNonRequiredCheck_isIgnored() {
        assertThat(RequiredChecks.judged(List.of("build"), List.of(done("build", "success", T0), done("lint", "failure", T0))))
            .isEqualTo(new RequiredChecks.Green(1));
    }

    @Test
    void redOutranksPending() {
        assertThat(RequiredChecks.judged(List.of("a", "b"), List.of(done("a", "failure", T0)))).isEqualTo(new RequiredChecks.Red(List.of("a:failure")));
    }
}
