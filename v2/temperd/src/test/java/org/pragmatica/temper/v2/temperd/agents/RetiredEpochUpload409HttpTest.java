package org.pragmatica.temper.v2.temperd.agents;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// S3 Invariant B, "Only the lease holder writes the record", breaking input "an upload from a revoked epoch": IB4 on
/// `PUT /agent/v1/records/{id}`. The lease holder's upload is `201` and turns the row `INGESTED`; an upload from an epoch the
/// row no longer holds (the host was re-admitted on epoch 2, so the ticket is not epoch 1's), from a host the row never named,
/// or for a row that is not `RUNNING` is `409` with no `records` row and the ticket row as it was; a retired host is `410`.
class RetiredEpochUpload409HttpTest extends AgentsTestBase {
    private static final String RECORD_ROWS = "SELECT count(*) FROM records";

    @Test
    void upload_ofLeaseHolder_isStoredAndIngests() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held", "RUNNING", running(HOST_A, 1), 1);
        stateSealed(HOST_A, 1, "held", recordJson("held", HOST_A, 1, "agent-1"));

        var response = uploadRecord(keyOf(HOST_A), "held", recordJson("held", HOST_A, 1, "agent-1"));

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(query("SELECT state FROM tickets WHERE id = 'held'")).isEqualTo("INGESTED");
        assertThat(query(RECORD_ROWS)).isEqualTo("1");
        assertThat(query("SELECT hash FROM records WHERE id = 'held'")).isEqualTo(response.body());
    }

    @Test
    void upload_fromRevokedEpoch_isConflictAndWritesNothing() throws Exception {
        insertHost(HOST_A, "ACTIVE", 2);
        insertTicket("rerun", "RUNNING", running(HOST_A, 2), 1);

        var response = uploadRecord(keyOf(HOST_A), "rerun", recordJson("rerun", HOST_A, 1, "agent-1"));

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(query("SELECT state FROM tickets WHERE id = 'rerun'")).isEqualTo("RUNNING");
        assertThat(query(RECORD_ROWS)).isEqualTo("0");
    }

    @Test
    void upload_fromHostThatDoesNotHoldTheLease_isConflict() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        insertTicket("ofB", "RUNNING", running(HOST_B, 1), 1);
        insertTicket("waiting", "WAITING", "{}", 0);

        assertThat(uploadRecord(keyOf(HOST_A), "ofB", recordJson("ofB", HOST_A, 1, "agent-1")).statusCode()).isEqualTo(409);
        assertThat(uploadRecord(keyOf(HOST_A), "waiting", recordJson("waiting", HOST_A, 1, "agent-1")).statusCode()).isEqualTo(409);
        assertThat(query("SELECT string_agg(id || '/' || state, ',' ORDER BY id) FROM tickets")).isEqualTo("ofB/RUNNING,waiting/WAITING");
        assertThat(query(RECORD_ROWS)).isEqualTo("0");
    }

    @Test
    void upload_ofRetiredHost_isGoneAndWritesNothing() throws Exception {
        insertHost(HOST_A, "RETIRED", 1);
        insertTicket("held", "RUNNING", running(HOST_A, 1), 1);

        var response = uploadRecord(keyOf(HOST_A), "held", recordJson("held", HOST_A, 1, "agent-1"));

        assertThat(response.statusCode()).isEqualTo(410);
        assertThat(query("SELECT state FROM tickets WHERE id = 'held'")).isEqualTo("RUNNING");
        assertThat(query(RECORD_ROWS)).isEqualTo("0");
    }

    @Test
    void upload_ofUnknownTicketOrOfAnotherRecord_isNotFoundOrBadRequest() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held", "RUNNING", running(HOST_A, 1), 1);

        assertThat(uploadRecord(keyOf(HOST_A), "nobody", recordJson("nobody", HOST_A, 1, "agent-1")).statusCode()).isEqualTo(404);
        assertThat(uploadRecord(keyOf(HOST_A), "held", recordJson("other", HOST_A, 1, "agent-1")).statusCode()).as("the record names another ticket").isEqualTo(400);
        assertThat(uploadRecord(keyOf(HOST_A), "held", recordJson("held", HOST_B, 1, "agent-1")).statusCode()).as("the record names another host").isEqualTo(400);
        assertThat(uploadRecord(keyOf(HOST_A), "held", "{not json").statusCode()).isEqualTo(400);
        assertThat(query("SELECT state FROM tickets WHERE id = 'held'")).isEqualTo("RUNNING");
        assertThat(query(RECORD_ROWS)).isEqualTo("0");
    }

    @Test
    void upload_withTheSubmitKey_isRefusedByRole() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held", "RUNNING", running(HOST_A, 1), 1);

        assertThat(uploadRecord(SUBMIT_KEY, "held", recordJson("held", HOST_A, 1, "agent-1")).statusCode()).isEqualTo(403);
        assertThat(query("SELECT state FROM tickets WHERE id = 'held'")).isEqualTo("RUNNING");
    }
}
