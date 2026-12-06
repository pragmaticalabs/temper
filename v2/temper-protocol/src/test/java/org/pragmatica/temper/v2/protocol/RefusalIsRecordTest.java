package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;

import static org.assertj.core.api.Assertions.assertThat;

/// VR4/VR7: a refused submit is a record like any other (every exit seals): exit refused(reason), no spec, verdict
/// REFUSED(reason), exit code 12 -- not a usage error.
class RefusalIsRecordTest {
    @Test
    void refusedSubmit_becomesASealedRecord_readingRefused() {
        var refusal = (SpecError.Refused) Spec.parse(Raw.build(List.of("verify", "-Dtest=X")), 64 * Raw.GIB).fold(cause -> cause, spec -> null);
        var record = TicketRecord.refused(TicketId.ticketId("t00000000009").unwrap(), refusal, "agent-1", Rec.T);

        assertThat(record.exit()).isEqualTo(Exit.Refused.refused(RefusalReason.RAW_SELECTOR));
        assertThat(record.spec().isPresent()).isFalse();
        assertThat(record.startedAt().isPresent()).isFalse();
        var verdict = VerdictRules.verdict(record).unwrap();
        assertThat(verdict.text()).isEqualTo("REFUSED(raw-selector)");
        assertThat(ExitCodes.exitCode(verdict)).isEqualTo(12);
    }

    @Test
    void malformedSpec_isNotARefusal() {
        var raw = org.pragmatica.temper.v2.protocol.spec.RawSpec.rawSpec("no-slash", Raw.SHA, "build", List.of("verify"), List.of(), List.of(),
                                                                         org.pragmatica.lang.Option.none(), 1, false, List.of(), false, "host", org.pragmatica.lang.Option.none());
        var failure = Spec.parse(raw, 64 * Raw.GIB).fold(cause -> cause, spec -> null);

        assertThat(failure).isNotInstanceOf(SpecError.Refused.class);
        assertThat(failure.stream().toList()).isNotEmpty().allMatch(SpecError.Malformed.class::isInstance);
    }

    /// tr_refusal: a refused record names its reason through `refusal()`; every other record has none.
    @Test
    void refusalAccessor_namesTheReasonOfARefusedRecordOnly() {
        var refusal = (SpecError.Refused) Spec.parse(Raw.build(List.of("verify", "-Dit.test=X")), 64 * Raw.GIB).fold(cause -> cause, spec -> null);
        var record = TicketRecord.refused(TicketId.ticketId("t00000000009").unwrap(), refusal, "agent-1", Rec.T);
        assertThat(record.refusal()).isEqualTo(org.pragmatica.lang.Option.some(RefusalReason.RAW_SELECTOR));
        assertThat(Rec.rec().build().refusal().isPresent()).isFalse();
    }
}
