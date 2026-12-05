package org.pragmatica.temper.v2.temperd.agents;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// S3 IB4 and design-v2-r13.md:1006: the record upload is `PUT /agent/v1/records/<id>`. Breaking input: the verb. A PUT of a valid
/// record is stored (`201`); a POST to the same path is not served (`404` or `405`) and writes nothing, so an agent that posts
/// its record learns it at once instead of finding it stored under the wrong verb.
class RecordUploadIsPutHttpTest extends AgentsTestBase {
    @Test
    void put_ofAValidRecord_isStored() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);
        stateSealed(HOST_A, 1, "held00000000", recordJson("held00000000", HOST_A, 1, "agent-1"));

        var stored = uploadRecord(keyOf(HOST_A), "held00000000", recordJson("held00000000", HOST_A, 1, "agent-1"));

        assertThat(stored.statusCode()).isEqualTo(201);
        assertThat(query("SELECT count(*) FROM records")).isEqualTo("1");
    }

    @Test
    void post_ofAValidRecord_isNotServedAndWritesNothing() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);

        var posted = postRecord(keyOf(HOST_A), "held00000000", recordJson("held00000000", HOST_A, 1, "agent-1"));

        assertThat(posted.statusCode()).isIn(404, 405);
        assertThat(query("SELECT count(*) FROM records")).isEqualTo("0");
        assertThat(query("SELECT state FROM tickets WHERE id = 'held00000000'")).isEqualTo("RUNNING");
    }
}
