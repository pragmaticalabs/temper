package org.pragmatica.temper.v2.temperd.agents;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// IngestAtomicTest (N2, delta-log-laneclose 1.5): a crash injected between the `records` and `blobs` inserts commits nothing. The crash
/// is a trigger on `blobs` that raises; the records insert, the archive insert and the state change are ONE transaction, so the ticket is
/// still `RUNNING`, no `records` row and no blob remain, and the upload is not acknowledged. With the trigger gone the same upload stores.
class IngestAtomicTest extends IngestTestBase {
    @Test
    void aFailureAfterTheRecordsInsert_commitsNothing() throws Exception {
        var archive = archive();
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", archive);
        arrangeSealed(record);
        sql("CREATE FUNCTION refuse_blob() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'injected crash'; END $$");
        sql("CREATE TRIGGER crash BEFORE INSERT ON blobs FOR EACH ROW EXECUTE FUNCTION refuse_blob()");

        var crashed = upload(record, archive);

        assertThat(crashed.statusCode()).as("not stored, not repeated").isNotIn(200, 201);
        assertThat(query("SELECT count(*) FROM records")).as("no records row").isEqualTo("0");
        assertThat(query("SELECT count(*) FROM blobs")).as("no blob").isEqualTo("0");
        assertThat(query("SELECT state FROM tickets WHERE id = '" + ID + "'")).isEqualTo("RUNNING");
        assertThat(answer(post(HOST_A, sealedPoll(1, ID, hashOf(record)))).acks()).as("no ack").isEmpty();

        sql("DROP TRIGGER crash ON blobs");

        assertThat(upload(record, archive).statusCode()).as("the retry stores").isEqualTo(201);
        assertThat(query("SELECT count(*) FROM records")).isEqualTo("1");
        assertThat(query("SELECT count(*) FROM blobs")).isEqualTo("1");
    }
}
