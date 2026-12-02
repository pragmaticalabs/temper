package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;

import static org.assertj.core.api.Assertions.assertThat;

/// VR4: a raw `-Dtest=` or `-Dit.test=` in the arguments is refused; the selection is structured (`tests`, `its`).
class RawSelectorRefusedTest {
    private static RefusalReason reasonOf(List<String> args) {
        var result = Spec.parse(Raw.build(args), 64 * Raw.GIB);

        assertThat(result.isFailure()).as(args.toString()).isTrue();
        return ((SpecError.Refused) result.fold(cause -> cause, spec -> null)).reason();
    }

    @Test
    void dTest_isRefused() {
        assertThat(reasonOf(List.of("verify", "-Dtest=FooTest"))).isEqualTo(RefusalReason.RAW_SELECTOR);
    }

    @Test
    void dItTest_isRefused() {
        assertThat(reasonOf(List.of("-Dit.test=FooIT"))).isEqualTo(RefusalReason.RAW_SELECTOR);
    }

    @Test
    void emptyDTest_isRefused() {
        assertThat(reasonOf(List.of("-Dtest="))).isEqualTo(RefusalReason.RAW_SELECTOR);
    }

    @Test
    void plainArguments_areAccepted() {
        assertThat(Spec.parse(Raw.build(List.of("clean", "verify", "-Pfast")), 64 * Raw.GIB).isSuccess()).isTrue();
    }
}
