package org.pragmatica.temper.v2.temperd.agents;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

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

    /// The lead's ruling (C-RP-OWNERS): the record travels as opaque bytes, so an agent whose encoder is not the controller's (the keys
    /// in another order, extra spaces) is stored and served as it wrote the file, and the hash is over those bytes.
    @Test
    void bytesThatAreNotTheMappersOutput_areStoredAndServedVerbatim() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held", "RUNNING", running(HOST_A, 1), 1);
        var opaque = differentEncoding(recordJson("held", HOST_A, 1, "agent-1"));
        post(HOST_A, sealedPoll(1, "held", hashOf(opaque)));

        var stored = uploadRecord(keyOf(HOST_A), "held", opaque);
        var body = Wire.MAPPER.readString(get(SUBMIT_KEY, "/api/v1/records/held").body(), Served.class).unwrap();

        assertThat(opaque).as("not what the controller's mapper writes").isNotEqualTo(recordJson("held", HOST_A, 1, "agent-1"));
        assertThat(stored.statusCode()).isEqualTo(201);
        assertThat(stored.body()).as("the hash is over the bytes as sent").isEqualTo(hashOf(opaque));
        assertThat(body.record()).as("served identical to the sealed file").isEqualTo(opaque);
        assertThat(body.sha256()).isEqualTo(hashOf(opaque));
    }

    /// The same record with its top-level keys in the reverse order and spaces around them.
    private static String differentEncoding(String json) {
        var members = new ArrayList<Map.Entry<?, ?>>(((Map<?, ?>) Wire.MAPPER.readString(json, Map.class).unwrap()).entrySet());
        var reversed = new LinkedHashMap<Object, Object>();

        Collections.reverse(members);
        members.forEach(member -> reversed.put(member.getKey(), member.getValue()));
        return "{ \n  " + Wire.MAPPER.writeAsString(reversed).unwrap().substring(1) + "\n";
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
