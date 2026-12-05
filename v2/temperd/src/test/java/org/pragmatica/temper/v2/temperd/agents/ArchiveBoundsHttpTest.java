package org.pragmatica.temper.v2.temperd.agents;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S3-ARCHIVE (design-v2-r13.md:1006): `PUT records/<id>` stores the record plus the bounded archive, and the controller enforces the
/// bounds itself: a log tail over 2 MiB, or record and archive over 16 MiB together, is refused `413` and NOTHING is stored (no records
/// row, no archives row, the ticket still `RUNNING`). Breaking inputs: a 17 MiB archive and a log tail of 2 MiB + 1. The bounds are
/// inclusive: a log tail of exactly 2 MiB is stored with its archive row.
class ArchiveBoundsHttpTest extends AgentsTestBase {
    private static final int MIB = 1 << 20;

    @Test
    void upload_withA17MiBArchive_isRefused413_andNothingIsStored() throws Exception {
        arrangeRunning();

        var refused = uploadBody(keyOf(HOST_A), "held00000000", envelope(recordJson("held00000000", HOST_A, 1, "agent-1"), "x", "r".repeat(17 * MIB)));

        assertThat(refused.statusCode()).isEqualTo(413);
        assertNothingStored();
    }

    @Test
    void upload_withALogTailOf2MiBPlusOne_isRefused413_andNothingIsStored() throws Exception {
        arrangeRunning();

        var refused = uploadBody(keyOf(HOST_A), "held00000000", envelope(recordJson("held00000000", HOST_A, 1, "agent-1"), "x".repeat(2 * MIB + 1), ""));

        assertThat(refused.statusCode()).isEqualTo(413);
        assertNothingStored();
    }

    @Test
    void upload_withALogTailOfExactly2MiB_isStoredWithItsArchiveRow() throws Exception {
        arrangeRunning();

        var stored = uploadBody(keyOf(HOST_A), "held00000000", envelope(recordJson("held00000000", HOST_A, 1, "agent-1"), "x".repeat(2 * MIB), "<testsuite/>"));

        assertThat(stored.statusCode()).isEqualTo(201);
        assertThat(query("SELECT count(*) FROM records")).isEqualTo("1");
        assertThat(query("SELECT octet_length(log_tail) || ',' || convert_from(reports, 'UTF8') FROM archives WHERE id = 'held00000000'"))
            .isEqualTo(2 * MIB + ",<testsuite/>");
    }

    @Test
    void upload_withNoArchive_isStoredWithAnEmptyArchiveRow() throws Exception {
        arrangeRunning();

        var stored = uploadRecord(keyOf(HOST_A), "held00000000", recordJson("held00000000", HOST_A, 1, "agent-1"));

        assertThat(stored.statusCode()).isEqualTo(201);
        assertThat(query("SELECT octet_length(log_tail) || ',' || octet_length(reports) FROM archives WHERE id = 'held00000000'")).isEqualTo("0,0");
    }

    @Test
    void upload_repeatWithAnotherArchive_isTheSameRecord_andTheFirstArchiveStays() throws Exception {
        arrangeRunning();
        var record = recordJson("held00000000", HOST_A, 1, "agent-1");

        var first = uploadBody(keyOf(HOST_A), "held00000000", envelope(record, "first", ""));
        var repeat = uploadBody(keyOf(HOST_A), "held00000000", envelope(record, "second, longer", ""));

        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(repeat.statusCode()).as("the same record, a longer log tail").isEqualTo(200);
        assertThat(query("SELECT count(*) FROM archives")).isEqualTo("1");
        assertThat(query("SELECT convert_from(log_tail, 'UTF8') FROM archives WHERE id = 'held00000000'")).isEqualTo("first");
    }

    private void arrangeRunning() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);
    }

    private void assertNothingStored() throws Exception {
        assertThat(query("SELECT count(*) FROM records")).isEqualTo("0");
        assertThat(query("SELECT count(*) FROM archives")).isEqualTo("0");
        assertThat(query("SELECT state FROM tickets WHERE id = 'held00000000'")).isEqualTo("RUNNING");
    }
}
