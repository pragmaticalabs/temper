package org.pragmatica.temper.v2.temperd.rows;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.StoredVerdict;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;

/// #445 and #461: an `INGESTED` row keeps the verdict stored at its seal and the rules version it was stored with, and reads them back as they were
/// written; a row written before the seal was stored (no verdict in its `state_detail`) still decodes, as an ingest with no stored verdict.
/// Breaking input: a verdict of version 3 read back under the running table's number, and an `UNDECIDED` seal.
class IngestedStoredVerdictRoundTripTest {
    private static final UtcInstant AT = UtcInstant.utcInstant("2026-12-12T05:00:00Z").unwrap();

    @Test
    void anIngestedRow_keepsItsStoredVerdictAndRulesVersion() {
        var state = Ingested.ingested("hash", AT, StoredVerdict.storedVerdict(Verdict.Failed.failed(FailureKind.TESTS), 3));
        var columns = StateCodec.encode(state).unwrap();

        assertThat(columns.detail()).contains("\"verdict\":\"FAILED(tests)\"").contains("\"rules_version\":3");
        assertThat(StateCodec.decode(columns.state(), columns.detail()).unwrap()).isEqualTo(state);
    }

    @Test
    void anUndecidedSeal_roundTrips() {
        var state = Ingested.ingested("hash", AT, StoredVerdict.storedVerdict(Verdict.Undecided.undecided(), 8));
        var columns = StateCodec.encode(state).unwrap();

        assertThat(StateCodec.decode(columns.state(), columns.detail()).unwrap()).isEqualTo(state);
    }

    @Test
    void anIngestedRowWrittenBeforeTheSealWasStored_decodesWithNoStoredVerdict() {
        var old = "{\"at\":\"2026-12-12T05:00:00Z\",\"hash\":\"hash\"}";

        assertThat(StateCodec.decode("INGESTED", old).unwrap()).isEqualTo(Ingested.ingested("hash", AT));
    }
}
