package org.pragmatica.temper.v2.protocol;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;

import static org.assertj.core.api.Assertions.assertThat;

/// Round 3, item 1 (M1 + L2): every token of the argument list is exactly one of an option, an option's value, a phase or a
/// goal, read from one table of Maven's command-line options; a token that is none of them is refused. The plants of the
/// checklist: five lists that must pass (the value of an option that takes one is never a phase) and five that must be refused.
class ArgumentClassifierTest {
    static Stream<List<String>> mustPass() {
        return Stream.of(List.of("-pl", "test", "verify"),
                         List.of("-P", "integration-test", "verify"),
                         List.of("-rf", ":m", "verify"),
                         List.of("-s", "settings.xml", "verify"),
                         List.of("clean", "install"));
    }

    static Stream<List<String>> mustRefuse() {
        return Stream.of(List.of("--unknown", "verify"),
                         List.of("--d", "test=X"),
                         List.of("--de=test=X"),
                         List.of("verify", "test"),
                         List.of("-Dtest=X"));
    }

    private static Object failureOf(List<String> args) {
        return Spec.parse(Raw.build(args), 64 * Raw.GIB).fold(cause -> cause, spec -> null);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mustPass")
    void theChecklistPlants_thatMustPass_pass(List<String> args) {
        assertThat(failureOf(args)).as(args.toString()).isNull();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mustRefuse")
    void theChecklistPlants_thatMustBeRefused_areRefused(List<String> args) {
        assertThat(failureOf(args)).as(args.toString()).isInstanceOf(SpecError.Refused.class);
    }

    /// The invariant: every token is classified before any rule applies, so an unknown token is refused as such whatever a later
    /// rule would also say: each of the four rules' own plants, with an unknown token beside.
    static Stream<List<String>> unknownBesideARulesPlant() {
        return Stream.of(List.of("--d", "test"),
                         List.of("--unknown", "-Dtest=X"),
                         List.of("--unknown", "-Dmaven.repo.local=/x"),
                         List.of("--unknown", "verify", "test"),
                         List.of("verify", "test", "--unknown"),
                         List.of("-Dtest=X", "--unknown"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unknownBesideARulesPlant")
    void anUnknownToken_isRefusedAsUnknown_beforeEveryRule(List<String> args) {
        var failure = failureOf(args);

        assertThat(failure).as(args.toString()).isInstanceOf(SpecError.Refused.class);
        assertThat(((SpecError.Refused) failure).reason()).as(args.toString()).isEqualTo(RefusalReason.UNKNOWN_ARGUMENT);
    }
}
