package org.pragmatica.temper.v2.protocol;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;


/// Round 4, the plants of the checklist. Item 1 (M1): a define is a define in every spelling Maven reads, `-D=<name>=<value>`
/// included, so the selector and repo-local rules see it. Item 2 (L1): an argument list that names no phase and no goal runs
/// nothing (`-s verify` gives `-s` the value `verify`); it is refused, with a reason of its own.
class OptionSplitPlantsTest {
    private static Object failureOf(List<String> args) {
        return Spec.parse(Raw.build(args),
                          64 * Raw.GIB)
                   .fold(cause -> cause, spec -> null);
    }

    private static String reasonOf(List<String> args) {
        var failure = failureOf(args);

        assertThat(failure).as(args.toString()).isInstanceOf(SpecError.Refused.class);

        return ((SpecError.Refused) failure).reason()
                                            .text();
    }

    static Stream<List<String>> selectorPlants() {
        return Stream.of(List.of("-D=test=X", "verify"),
                         List.of("-Dtest=X", "verify"),
                         List.of("-D", "test=X", "verify"),
                         List.of("--define=test=X", "verify"),
                         List.of("--define", "test=X", "verify"),
                         List.of("-D=it.test=X", "verify"));
    }

    static Stream<List<String>> repoPlants() {
        return Stream.of(List.of("-D=maven.repo.local=/x", "verify"),
                         List.of("-Dmaven.repo.local=/x", "verify"),
                         List.of("-D", "maven.repo.local=/x", "verify"),
                         List.of("--define=maven.repo.local=/x", "verify"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("selectorPlants")
    void aSelectorDefine_isRefusedInEverySpelling(List<String> args) {
        assertThat(reasonOf(args)).isEqualTo(RefusalReason.RAW_SELECTOR.text());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("repoPlants")
    void aRepoLocalDefine_isRefusedInEverySpelling(List<String> args) {
        assertThat(reasonOf(args)).isEqualTo(RefusalReason.RAW_REPO_LOCAL.text());
    }

    @Test
    void aDefineWithNoName_isNoDefine() {
        assertThat(reasonOf(List.of("-D", "=test=X", "verify"))).isEqualTo(RefusalReason.UNKNOWN_ARGUMENT.text());
        assertThat(reasonOf(List.of("-D=", "verify"))).isEqualTo(RefusalReason.UNKNOWN_ARGUMENT.text());
    }

    static Stream<List<String>> noPhasePlants() {
        return Stream.of(List.of("-s", "verify"),
                         List.of("-pl", "verify"),
                         List.of("-pl", "m"),
                         List.of("--help"),
                         List.of("-v"),
                         List.of());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("noPhasePlants")
    void anArgumentListWithNoPhaseOrGoal_isRefused(List<String> args) {
        assertThat(reasonOf(args)).isEqualTo("no-phase-or-goal");
    }

    @Test
    void aProjectListBesideAPhase_passes() {
        assertThat(failureOf(List.of("-pl", "m", "verify"))).isNull();
        assertThat(failureOf(List.of("-pl=m", "verify"))).isNull();
        assertThat(failureOf(List.of("-s", "settings.xml", "surefire:test"))).isNull();
    }

    @Test
    void aMutateJob_hasNoMavenArguments_andIsNotRefusedForThat() {
        assertThat(Spec.parse(Raw.mutate(List.of("m1")),
                              64 * Raw.GIB).isSuccess()).isTrue();
    }
}
