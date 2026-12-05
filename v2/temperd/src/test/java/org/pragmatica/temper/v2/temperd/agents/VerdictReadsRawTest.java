package org.pragmatica.temper.v2.temperd.agents;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// VerdictReadsRawTest (N4, delta-log-laneclose 1.2, Invariant R): the verdict and the record the ticket GET serves, and the record GET,
/// come from `records.raw` verified against `records.hash` and `tickets.sealed_hash`; `records.body` (jsonb) is an index only. Failure
/// inputs: a field changed in `body` alone is NOT seen; a changed `raw`, or a changed `sealed_hash`, is a broken chain (`500`).
class VerdictReadsRawTest extends IngestTestBase {
    private static final String TICKET = "/api/v1/tickets/" + ID;
    private static final String RECORD = "/api/v1/records/" + ID;

    private String record;

    private void arrangeIngested() throws Exception {
        var archive = archive();

        record = sealedRecord(ID, HOST_A, 1, "agent-1", archive);
        arrangeSealed(record);
        assertThat(upload(record, archive).statusCode()).isEqualTo(201);
    }

    @Test
    void aFieldChangedInJsonbAlone_isNotSeen_byTheVerdictTheTicketGetOrTheRecordGet() throws Exception {
        arrangeIngested();
        var before = get(SUBMIT_KEY, TICKET).body();

        sql("UPDATE records SET body = jsonb_set(body, '{agent_version}', '\"tampered\"') WHERE id = '" + ID + "'");
        var after = get(SUBMIT_KEY, TICKET);

        assertThat(before).contains("agent-1");
        assertThat(after.statusCode()).isEqualTo(200);
        assertThat(after.body()).as("the true outcome, from raw").isEqualTo(before).doesNotContain("tampered");
        assertThat(get(SUBMIT_KEY, RECORD).body()).contains(hashOf(record)).doesNotContain("tampered");
    }

    @Test
    void changedRawBytes_areABrokenChain_notAnOutcome() throws Exception {
        arrangeIngested();

        sql("UPDATE records SET raw = convert_to(replace(convert_from(raw, 'UTF8'), 'agent-1', 'agent-2'), 'UTF8') WHERE id = '" + ID + "'");

        assertThat(get(SUBMIT_KEY, TICKET).statusCode()).isEqualTo(500);
        assertThat(get(SUBMIT_KEY, RECORD).statusCode()).isEqualTo(500);
    }

    @Test
    void aChangedSealedHash_isABrokenChain() throws Exception {
        arrangeIngested();

        sql("UPDATE tickets SET sealed_hash = repeat('0', 64) WHERE id = '" + ID + "'");

        assertThat(get(SUBMIT_KEY, TICKET).statusCode()).isEqualTo(500);
        assertThat(get(SUBMIT_KEY, RECORD).statusCode()).isEqualTo(500);
    }
}
