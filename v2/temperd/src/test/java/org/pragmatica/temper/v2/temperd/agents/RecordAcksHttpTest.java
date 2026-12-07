package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// RP-B 10c (design 5.1 and 3.1: the agent deletes its buffer on the acknowledgement): the poll answer's `acks[]` lists the ids of
/// records the controller STORED, and never before. MARKED GUESS (the design names `acks[ids]` and no source): an id is acked when it
/// is in the poll's `sealed[]` and the stored record's hash is the hash stated there (the hash covers the record's host and epoch, so
/// the stored record is the one that host's epoch uploaded).
class RecordAcksHttpTest extends AgentsTestBase {
    @Test
    void ack_comesAfterTheStore_andOnlyForTheStatedHash() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);
        var record = recordJson("held00000000", HOST_A, 1, "agent-1");
        var hash = hashOf(record);

        var before = answer(post(HOST_A, sealedPoll(1, "held00000000", hash)));
        var stored = uploadRecord(keyOf(HOST_A), "held00000000", record);
        var after = answer(post(HOST_A, sealedPoll(1, "held00000000", hash)));
        var otherHash = answer(post(HOST_A, sealedPoll(1, "held00000000", hashOf(recordJson("held00000000", HOST_A, 1, "agent-2")))));
        var notStated = answer(post(HOST_A, poll(1, List.of())));

        assertThat(before.acks()).as("sealed on the host, not yet stored: no ack").isEmpty();
        assertThat(stored.statusCode()).isEqualTo(201);
        assertThat(after.acks()).as("stored: acked").containsExactly(TicketId.fromWire("held00000000"));
        assertThat(otherHash.acks()).as("a stated hash that is not the stored one: no ack").isEmpty();
        assertThat(notStated.acks()).as("an id the poll does not state: no ack").isEmpty();
    }
}
