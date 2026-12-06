package org.pragmatica.temper.v2.temperd.agents;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// IngestRefusesChangedArchiveTest (H1b, delta-log-laneclose 1.5): the archive bytes changed in the agent's buffer after the seal are
/// refused by ingest check 2 (sha256(archive) = the record's `archive.sha256`): nothing stored, the ticket stays `RUNNING`, the alarm
/// `upload-refused(held)` opens, and the sealed archive is still accepted afterwards (the agent keeps its buffer).
class IngestRefusesChangedArchiveTest extends IngestTestBase {
    @Test
    void archiveChangedAfterTheSeal_isRefused_notStored_andAlarmed() throws Exception {
        var sealedArchive = archive();
        var changed = archiveOf(LOG.replace("one", "ONE"));
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", sealedArchive);
        arrangeSealed(record);

        var refused = upload(record, changed);

        assertThat(changed).as("a valid tar of the same size, other bytes").hasSameSizeAs(sealedArchive).isNotEqualTo(sealedArchive);
        assertThat(refused.statusCode()).isEqualTo(409);
        assertNothingStored();
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).contains("upload-refused(" + ID + ")");
    }

    @Test
    void theSealedArchive_isStillAccepted_andIsStoredAsOneArchiveBlob() throws Exception {
        var sealedArchive = archive();
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", sealedArchive);
        arrangeSealed(record);
        upload(record, archiveOf(LOG.replace("one", "ONE")));

        var stored = upload(record, sealedArchive);

        assertThat(stored.statusCode()).isEqualTo(201);
        assertThat(query("SELECT encode(sha256(tar), 'hex') || '/' || octet_length(tar) FROM archives WHERE id = '" + ID + "'"))
            .isEqualTo(sha256(sealedArchive) + "/" + sealedArchive.length);
        assertThat(query("SELECT count(*) FROM archives")).isEqualTo("1");
    }

    @Test
    void noArchive_isRefused_theRecordNamesOne() throws Exception {
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", archive());
        arrangeSealed(record);

        var refused = uploadBody(keyOf(HOST_A), ID, "{\"record_b64\":\"" + base64(record) + "\"}");

        assertThat(refused.statusCode()).isEqualTo(409);
        assertNothingStored();
    }
}
