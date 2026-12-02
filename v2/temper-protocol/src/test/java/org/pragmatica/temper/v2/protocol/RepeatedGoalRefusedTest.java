package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;

import static org.assertj.core.api.Assertions.assertThat;

/// VR4: the same test goal twice is refused (a repeated goal runs the suite twice and double-counts).
class RepeatedGoalRefusedTest {
    @Test
    void sameTestGoalTwice_isRefused() {
        var result = Spec.parse(Raw.build(List.of("verify", "-Pfast", "verify")), 64 * Raw.GIB);

        assertThat(result.isFailure()).isTrue();
        assertThat(((SpecError.Refused) result.fold(cause -> cause, spec -> null)).reason()).isEqualTo(RefusalReason.REPEATED_TEST_GOAL);
    }

    @Test
    void repeatedNonTestGoal_isAccepted() {
        assertThat(Spec.parse(Raw.build(List.of("clean", "clean", "verify")), 64 * Raw.GIB).isSuccess()).isTrue();
    }

    @Test
    void anArgumentWithWhitespace_isRefused() {
        var result = Spec.parse(Raw.build(List.of("verify -DskipITs")), 64 * Raw.GIB);

        assertThat(((SpecError.Refused) result.fold(cause -> cause, spec -> null)).reason()).isEqualTo(RefusalReason.WHITESPACE_ARGUMENT);
    }
}
