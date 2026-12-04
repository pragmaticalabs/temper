package org.pragmatica.temper.v2.temperd.agents;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// RP-B 14b: the record the controller serves is the record it stored, byte for byte, with its hash and the archive's log tail.
/// MARKED GUESS (the design names no read route): `GET /api/v1/records/{id}`, role `submit`, answers
/// `{"sha256": ..., "record": <the stored text>, "log_tail": ..., "reports": ...}`; `record` is a JSON string, so its text is the stored
/// bytes unescaped (a JSON object would be re-ordered by the reader).
class RecordRoundTripHttpTest extends AgentsTestBase {
    /// The answer of the read route.
    record Served(String sha256, String record, String logTail, String reports) {}

    @Test
    void getBytes_equalPutBytes_andTheHashMatches() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held", "RUNNING", running(HOST_A, 1), 1);
        var record = recordJson("held", HOST_A, 1, "agent-1");
        post(HOST_A, sealedPoll(1, "held", hashOf(record)));
        var stored = uploadBody(keyOf(HOST_A), "held", envelope(record, "last log line", "<testsuite/>"));

        var served = get(SUBMIT_KEY, "/api/v1/records/held");
        var body = Wire.MAPPER.readString(served.body(), Served.class).unwrap();

        assertThat(stored.statusCode()).isEqualTo(201);
        assertThat(served.statusCode()).isEqualTo(200);
        assertThat(body.record()).as("GET bytes == the sealed bytes").isEqualTo(record);
        assertThat(hashOf(body.record())).as("the hash of the served bytes").isEqualTo(body.sha256()).isEqualTo(stored.body());
        assertThat(body.logTail()).isEqualTo("last log line");
        assertThat(body.reports()).isEqualTo("<testsuite/>");
        assertThat(record.getBytes(StandardCharsets.UTF_8)).isEqualTo(body.record().getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void aRecordNotStored_isNotFound_andTheAgentKeyIsNotAllowed() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held", "RUNNING", running(HOST_A, 1), 1);

        assertThat(get(SUBMIT_KEY, "/api/v1/records/held").statusCode()).as("running, nothing stored").isEqualTo(404);
        assertThat(get(SUBMIT_KEY, "/api/v1/records/nobody").statusCode()).isEqualTo(404);
        assertThat(get(keyOf(HOST_A), "/api/v1/records/held").statusCode()).as("the agent role does not read records").isEqualTo(403);
    }
}
