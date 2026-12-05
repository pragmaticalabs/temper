package org.pragmatica.temper.v2.temperd.agents;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// S3 Invariant B, "Only the lease holder writes the record", breaking input "a second hash": the first record's hash is kept.
/// A repeat of the same bytes answers `200` and writes nothing; a different record for the same ticket (the same lease, another
/// hash) answers `409` and the `records` row and the ingested ticket still hold the first one.
class RecordConflictKeepsFirstHttpTest extends AgentsTestBase {
    @Test
    void secondHash_isConflict_andFirstStaysStored() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held", "RUNNING", running(HOST_A, 1), 1);
        var first = recordJson("held", HOST_A, 1, "agent-first");
        var second = recordJson("held", HOST_A, 1, "agent-second");
        stateSealed(HOST_A, 1, "held", first);

        var stored = uploadRecord(keyOf(HOST_A), "held", first);
        var repeat = uploadRecord(keyOf(HOST_A), "held", first);
        var conflict = uploadRecord(keyOf(HOST_A), "held", second);

        assertThat(stored.statusCode()).isEqualTo(201);
        assertThat(repeat.statusCode()).as("a repeat of the stored hash").isEqualTo(200);
        assertThat(conflict.statusCode()).as("a second, different hash").isEqualTo(409);
        assertThat(query("SELECT count(*) FROM records")).isEqualTo("1");
        assertThat(query("SELECT hash FROM records WHERE id = 'held'")).isEqualTo(stored.body());
        assertThat(query("SELECT convert_from(raw, 'UTF8')::jsonb->>'agent_version' FROM records WHERE id = 'held'")).isEqualTo("agent-first");
        assertThat(query("SELECT state_detail->>'hash' FROM tickets WHERE id = 'held'")).isEqualTo(stored.body());
    }
}
