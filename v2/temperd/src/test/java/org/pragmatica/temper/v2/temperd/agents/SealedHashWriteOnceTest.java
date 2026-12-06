package org.pragmatica.temper.v2.temperd.agents;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// SealedHashWriteOnceTest (N2, delta-log-laneclose 1.1): `tickets.sealed_hash` has one writer, the poll; it is written once, and only
/// by the lease holder (the ticket `RUNNING` on that host and epoch). A later `sealed[]` with H' != H, even for an ingested id, changes
/// nothing and opens the alarm `sealed-hash-conflict(<id>)`.
class SealedHashWriteOnceTest extends IngestTestBase {
    private static final String HASH = "SELECT coalesce(sealed_hash, 'none') FROM tickets WHERE id = '" + ID + "'";

    @Test
    void thePollOfTheLeaseHolder_writesH() throws Exception {
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", archive());
        arrangeSealed(record);

        assertThat(query(HASH)).isEqualTo(hashOf(record));
    }

    @Test
    void aPollOfAnotherHost_writesNothing() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        insertTicket(ID, "RUNNING", running(HOST_A, 1), 1);

        post(HOST_B, sealedPoll(1, ID, hashOf("not the lease holder's")));

        assertThat(query(HASH)).isEqualTo("none");
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).doesNotContain("sealed-hash-conflict");
    }

    /// The write-once clause (`sealed_hash IS NULL`) is reached only by a ticket that is still `RUNNING` on the lease holder with H already
    /// written: the state and host guards of the statement pass, so only the clause refuses H'. (An ingested id is refused by the state
    /// guard before the clause is read: the next test.)
    @Test
    void aSecondHashWhileStillRunningOnTheLeaseHolder_changesNothing_andRaisesTheAlarm() throws Exception {
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", archive());
        arrangeSealed(record);
        assertThat(query("SELECT state FROM tickets WHERE id = '" + ID + "'")).isEqualTo("RUNNING");

        post(HOST_A, sealedPoll(1, ID, hashOf(sealedRecord(ID, HOST_A, 1, "agent-2", archive()))));

        assertThat(query(HASH)).as("H stays").isEqualTo(hashOf(record));
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).contains("sealed-hash-conflict(" + ID + ")");
    }

    @Test
    void aSecondHashForAnIngestedId_changesNothing_andRaisesTheAlarm() throws Exception {
        var archive = archive();
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", archive);
        arrangeSealed(record);
        upload(record, archive);

        post(HOST_A, sealedPoll(1, ID, hashOf(sealedRecord(ID, HOST_A, 1, "agent-2", archive))));

        assertThat(query(HASH)).as("H stays").isEqualTo(hashOf(record));
        assertThat(query("SELECT state FROM tickets WHERE id = '" + ID + "'")).isEqualTo("INGESTED");
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).contains("sealed-hash-conflict(" + ID + ")");
        assertThat(answer(post(HOST_A, sealedPoll(1, ID, hashOf(record)))).acks()).as("the sealed one is still acked").hasSize(1);
    }

    @Test
    void theSameHashAgain_isNotAConflict() throws Exception {
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", archive());
        arrangeSealed(record);

        post(HOST_A, sealedPoll(1, ID, hashOf(record)));

        assertThat(query(HASH)).isEqualTo(hashOf(record));
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).doesNotContain("sealed-hash-conflict");
    }
}
