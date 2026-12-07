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
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);
        stateSealed(HOST_A, 1, "held00000000", recordJson("held00000000", HOST_A, 1, "agent-1"));

        var response = uploadRecord(keyOf(HOST_A), "held00000000", recordJson("held00000000", HOST_A, 1, "agent-1"));

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(query("SELECT state FROM tickets WHERE id = 'held00000000'")).isEqualTo("INGESTED");
        assertThat(query(RECORD_ROWS)).isEqualTo("1");
        assertThat(query("SELECT hash FROM records WHERE id = 'held00000000'")).isEqualTo(response.body());
    }

    @Test
    void upload_fromRevokedEpoch_isConflictAndWritesNothing() throws Exception {
        insertHost(HOST_A, "ACTIVE", 2);
        insertTicket("rerun0000000", "RUNNING", running(HOST_A, 2), 1);

        var response = uploadRecord(keyOf(HOST_A), "rerun0000000", recordJson("rerun0000000", HOST_A, 1, "agent-1"));

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(query("SELECT state FROM tickets WHERE id = 'rerun0000000'")).isEqualTo("RUNNING");
        assertThat(query(RECORD_ROWS)).isEqualTo("0");
    }

    @Test
    void upload_fromHostThatDoesNotHoldTheLease_isConflict() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        insertTicket("ofb000000000", "RUNNING", running(HOST_B, 1), 1);
        insertTicket("waiting00000", "WAITING", "{}", 0);

        assertThat(uploadRecord(keyOf(HOST_A), "ofb000000000", recordJson("ofb000000000", HOST_A, 1, "agent-1")).statusCode()).isEqualTo(409);
        assertThat(uploadRecord(keyOf(HOST_A), "waiting00000", recordJson("waiting00000", HOST_A, 1, "agent-1")).statusCode()).isEqualTo(409);
        assertThat(query("SELECT string_agg(id || '/' || state, ',' ORDER BY id) FROM tickets")).isEqualTo("ofb000000000/RUNNING,waiting00000/WAITING");
        assertThat(query(RECORD_ROWS)).isEqualTo("0");
    }

    @Test
    void upload_ofRetiredHost_isGoneAndWritesNothing() throws Exception {
        insertHost(HOST_A, "RETIRED", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);

        var response = uploadRecord(keyOf(HOST_A), "held00000000", recordJson("held00000000", HOST_A, 1, "agent-1"));

        assertThat(response.statusCode()).isEqualTo(410);
        assertThat(query("SELECT state FROM tickets WHERE id = 'held00000000'")).isEqualTo("RUNNING");
        assertThat(query(RECORD_ROWS)).isEqualTo("0");
    }

    @Test
    void upload_ofUnknownTicketOrOfAnotherRecord_isNotFoundOrBadRequest() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);

        assertThat(uploadRecord(keyOf(HOST_A), "nobody000000", recordJson("nobody000000", HOST_A, 1, "agent-1")).statusCode()).isEqualTo(404);
        assertThat(uploadRecord(keyOf(HOST_A), "held00000000", recordJson("other0000000", HOST_A, 1, "agent-1")).statusCode()).as("the record names another ticket").isEqualTo(400);
        assertThat(uploadRecord(keyOf(HOST_A), "held00000000", recordJson("held00000000", HOST_B, 1, "agent-1")).statusCode()).as("the record names another host").isEqualTo(400);
        assertThat(uploadRecord(keyOf(HOST_A), "held00000000", "{not json").statusCode()).isEqualTo(400);
        assertThat(query("SELECT state FROM tickets WHERE id = 'held00000000'")).isEqualTo("RUNNING");
        assertThat(query(RECORD_ROWS)).isEqualTo("0");
    }

    @Test
    void upload_withTheSubmitKey_isRefusedByRole() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);

        assertThat(uploadRecord(SUBMIT_KEY, "held00000000", recordJson("held00000000", HOST_A, 1, "agent-1")).statusCode()).isEqualTo(403);
        assertThat(query("SELECT state FROM tickets WHERE id = 'held00000000'")).isEqualTo("RUNNING");
    }
}
