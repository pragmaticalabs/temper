package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;

import static org.assertj.core.api.Assertions.assertThat;

/// VR4: `--mem` above 0.75 of the host's MemTotal is refused; the bound itself is accepted.
class BudgetOverScoreBoundRefusedTest {
    private static final long MEM_TOTAL = 64 * Raw.GIB;

    private static org.pragmatica.lang.Result<Spec> parseWithMem(int gib) {
        return Spec.parse(Raw.build(List.of("verify"), List.of(), List.of(), Option.some(gib)), MEM_TOTAL);
    }

    @Test
    void memAboveThreeQuartersOfMemTotal_isRefused() {
        var result = parseWithMem(49);

        assertThat(result.isFailure()).isTrue();
        assertThat(((SpecError.Refused) result.fold(cause -> cause, spec -> null)).reason()).isEqualTo(RefusalReason.BUDGET_OVER_SCORE_BOUND);
    }

    @Test
    void memAtTheBound_isAccepted() {
        assertThat(parseWithMem(48).isSuccess()).isTrue();
    }

    @Test
    void noMem_isAccepted() {
        assertThat(Spec.parse(Raw.build(List.of("verify")), MEM_TOTAL).isSuccess()).isTrue();
    }
}
