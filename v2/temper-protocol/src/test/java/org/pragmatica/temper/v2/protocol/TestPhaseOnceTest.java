package org.pragmatica.temper.v2.protocol;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;

import static org.assertj.core.api.Assertions.assertThat;

/// Round 2, item 2 (L2): the argument list runs the test phase at most once. Two lifecycle phases that both include `test`, or
/// one of them together with a surefire or failsafe goal, run the suite twice (a repeated goal in the same spelling was
/// refused already). Built from the lifecycle itself: every phase from `test` on includes `test`.
class TestPhaseOnceTest {
    /// The default lifecycle from `test` on: each of these runs `surefire:test`.
    private static final List<String> PHASES = List.of("test", "prepare-package", "package", "pre-integration-test", "integration-test", "post-integration-test", "verify", "install", "deploy");
    private static final List<String> PLUGIN_GOALS = List.of("surefire:test", "failsafe:integration-test", "failsafe:verify");

    static Stream<List<String>> overlapping() {
        var pairs = new ArrayList<List<String>>();
        for (var first : PHASES) {
            for (var second : PHASES) {
                pairs.add(List.of(first, second));
            }
            for (var goal : PLUGIN_GOALS) {
                pairs.add(List.of(first, goal));
                pairs.add(List.of(goal, first));
            }
        }
        pairs.add(List.of("verify", "-Pfast", "test"));
        pairs.add(List.of("clean", "install", "-DskipITs", "verify"));
        return pairs.stream();
    }

    private static Object failureOf(List<String> args) {
        return Spec.parse(Raw.build(args), 64 * Raw.GIB).fold(cause -> cause, spec -> null);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("overlapping")
    void twoPhasesThatRunTheTests_orAPhaseAndATestGoal_areRefused(List<String> args) {
        var failure = failureOf(args);

        assertThat(failure).as(args.toString()).isInstanceOf(SpecError.Refused.class);
        assertThat(((SpecError.Refused) failure).reason()).isEqualTo(RefusalReason.REPEATED_TEST_GOAL);
    }

    /// The plants of the checklist, spelled out.
    @Test
    void thePlants_areRefused() {
        assertThat(failureOf(List.of("verify", "test"))).isInstanceOf(SpecError.Refused.class);
        assertThat(failureOf(List.of("verify", "install"))).isInstanceOf(SpecError.Refused.class);
    }

    /// Controls: one phase, a phase before `test`, the failsafe pair and the two plugins' goals run the suite once each.
    @ParameterizedTest(name = "{0}")
    @MethodSource("accepted")
    void aSingleRunOfTheTests_isAccepted(List<String> args) {
        assertThat(Spec.parse(Raw.build(args), 64 * Raw.GIB).isSuccess()).as(args.toString()).isTrue();
    }

    static Stream<List<String>> accepted() {
        return Stream.concat(PHASES.stream().map(phase -> List.of("clean", phase, "-Pfast")),
                             Stream.of(List.of("compile"),
                                       List.of("clean", "process-test-classes"),
                                       List.of("failsafe:integration-test", "failsafe:verify"),
                                       List.of("surefire:test", "failsafe:integration-test"),
                                       List.of("surefire:test", "failsafe:integration-test", "failsafe:verify")));
    }
}
