package org.pragmatica.temper.v2.temperd.agents;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S3-ARCHIVE (design-v2-r13.md:1006) as C-LOGLANE reads it (delta-log-laneclose 1.1): the controller enforces the bounds itself. Record
/// and archive over `RecordBound.STORED_LIMIT` together (decoded) are refused `413` before any row is read, and NOTHING is stored (the `log` bound of 2 MiB is an ingest
/// check, `409`: [IngestRefusesOversizeLogTest]). The archive is one `archives` row keyed by the ticket id; a repeat of the
/// stored record is `200` and writes nothing, so the archive blob stays the first.
class ArchiveBoundsHttpTest extends IngestTestBase {
    private static final int MIB = 1 << 20;

    @Test
    void upload_withA17MiBArchive_isRefused413_andNothingIsStored() throws Exception {
        var archive = new byte[17 * MIB];
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", archive);
        arrangeSealed(record);

        var refused = upload(record, archive);

        assertThat(refused.statusCode()).isEqualTo(413);
        assertNothingStored();
    }

    @Test
    void upload_isStoredWithItsArchiveAsOneBlob() throws Exception {
        var archive = archive();
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", archive);
        arrangeSealed(record);

        var stored = upload(record, archive);

        assertThat(stored.statusCode()).isEqualTo(201);
        assertThat(query("SELECT count(*) FROM records")).isEqualTo("1");
        assertThat(query("SELECT encode(sha256(tar), 'hex') || '/' || octet_length(tar) FROM archives WHERE id = '" + ID + "'")).isEqualTo(sha256(archive) + "/" + archive.length);
    }

    @Test
    void upload_repeatWithAnotherArchive_isTheSameRecord_andTheFirstArchiveStays() throws Exception {
        var archive = archive();
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", archive);
        arrangeSealed(record);

        var first = upload(record, archive);
        var repeat = upload(record, archiveOf("second, longer log\n"));

        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(repeat.statusCode()).as("the same record").isEqualTo(200);
        assertThat(query("SELECT count(*) FROM archives")).isEqualTo("1");
        assertThat(query("SELECT encode(sha256(tar), 'hex') FROM archives")).isEqualTo(sha256(archive));
    }
}
