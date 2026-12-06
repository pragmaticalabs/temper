package org.pragmatica.temper.v2.temperd.agents;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// RP-B, the LEVEL A invariant (IB4): the record the controller stores is the record the agent sealed, byte for byte. The agent states
/// `sealed[{id,hash}]` in its poll; a `PUT records` whose record hashes to anything else is REFUSED: not stored, not acked, the ticket
/// stays `RUNNING`, and the alarm `upload-refused(<id>)` opens. MARKED GUESSES: the refusal is `409` (IB4: every other upload is `409`),
/// an upload with no prior statement is refused the same way, and the FIRST statement per (ticket, host, epoch) is the one kept.
class UploadHashGuardHttpTest extends AgentsTestBase {
    private static final String ALARM = "upload-refused(held00000000)";

    @Test
    void oneMutatedByte_isRefused_notStored_notAcked_andAlarmed() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);
        var sealed = recordJson("held00000000", HOST_A, 1, "agent-1");
        var mutated = sealed.replace("agent-1", "agent-2");
        post(HOST_A, sealedPoll(1, "held00000000", hashOf(sealed)));

        var refused = uploadRecord(keyOf(HOST_A), "held00000000", mutated);
        var acks = answer(post(HOST_A, sealedPoll(1, "held00000000", hashOf(sealed)))).acks();

        assertThat(mutated).as("one byte differs").hasSameSizeAs(sealed).isNotEqualTo(sealed);
        assertThat(refused.statusCode()).isEqualTo(409);
        assertThat(query("SELECT count(*) FROM records")).as("nothing stored").isEqualTo("0");
        assertThat(query("SELECT count(*) FROM archives")).as("no archive stored").isEqualTo("0");
        assertThat(query("SELECT state FROM tickets WHERE id = 'held00000000'")).isEqualTo("RUNNING");
        assertThat(acks).as("no ack on a refusal").isEmpty();
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).contains(ALARM);
    }

    @Test
    void theSealedRecord_isStillAccepted_afterARefusal_andTheAlarmCloses() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);
        var sealed = recordJson("held00000000", HOST_A, 1, "agent-1");
        post(HOST_A, sealedPoll(1, "held00000000", hashOf(sealed)));
        uploadRecord(keyOf(HOST_A), "held00000000", sealed.replace("agent-1", "agent-2"));

        var retry = uploadRecord(keyOf(HOST_A), "held00000000", sealed);

        assertThat(retry.statusCode()).isEqualTo(201);
        assertThat(retry.body()).isEqualTo(hashOf(sealed));
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).as("the ticket is ingested: the alarm is closed").doesNotContain(ALARM);
        assertThat(answer(post(HOST_A, sealedPoll(1, "held00000000", hashOf(sealed)))).acks()).containsExactly(TicketId.fromWire("held00000000"));
    }

    /// C-V233-R1 item 3, the controller's half (a pin: it held before): the order PUT, then poll. The PUT before the poll stated H is
    /// refused `409` (the agent treats it as transient), the poll states H, the same PUT is stored, the alarm closes and the ack follows.
    @Test
    void aPutBeforeThePollStatedTheHash_isRefused_andTheSameRecordIsStoredAfterThePoll() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);
        var sealed = recordJson("held00000000", HOST_A, 1, "agent-1");

        var early = uploadRecord(keyOf(HOST_A), "held00000000", sealed);
        post(HOST_A, sealedPoll(1, "held00000000", hashOf(sealed)));
        var later = uploadRecord(keyOf(HOST_A), "held00000000", sealed);

        assertThat(early.statusCode()).isEqualTo(409);
        assertThat(later.statusCode()).isEqualTo(201);
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).doesNotContain(ALARM);
        assertThat(answer(post(HOST_A, sealedPoll(1, "held00000000", hashOf(sealed)))).acks()).containsExactly(TicketId.fromWire("held00000000"));
    }

    @Test
    void noStatement_isRefused_notStored_andAlarmed() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);

        var refused = uploadRecord(keyOf(HOST_A), "held00000000", recordJson("held00000000", HOST_A, 1, "agent-1"));

        assertThat(refused.statusCode()).isEqualTo(409);
        assertThat(query("SELECT count(*) FROM records")).isEqualTo("0");
        assertThat(query("SELECT state FROM tickets WHERE id = 'held00000000'")).isEqualTo("RUNNING");
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).contains(ALARM);
    }

    @Test
    void theFirstStatementStays_aLaterOtherHashDoesNotReplaceIt() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);
        var first = recordJson("held00000000", HOST_A, 1, "agent-1");
        var second = recordJson("held00000000", HOST_A, 1, "agent-2");
        post(HOST_A, sealedPoll(1, "held00000000", hashOf(first)));
        post(HOST_A, sealedPoll(1, "held00000000", hashOf(second)));

        var refused = uploadRecord(keyOf(HOST_A), "held00000000", second);

        assertThat(refused.statusCode()).isEqualTo(409);
        assertThat(query("SELECT count(*) FROM records")).isEqualTo("0");
    }
}
