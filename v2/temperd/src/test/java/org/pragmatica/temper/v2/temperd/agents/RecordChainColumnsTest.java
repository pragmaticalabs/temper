package org.pragmatica.temper.v2.temperd.agents;

import java.sql.SQLException;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The schema half of C-LOGLANE RP-B (delta-log-laneclose 5): each constraint refuses its failure input by its own name, so a refusal for
/// another reason (a missing column) is not taken for the guard. `records.raw` is NOT NULL with no default; an `INGESTED` ticket has a
/// `sealed_hash`; `blobs.content` is NULL only in an archive tombstone.
class RecordChainColumnsTest extends IngestTestBase {
    @Test
    void aRecordWithoutRawBytes_isRefused() throws Exception {
        insertTicket(ID, "RUNNING", running(HOST_A, 1), 1);

        assertThatThrownBy(() -> sql("INSERT INTO records(id, hash, body) VALUES ('" + ID + "', 'h', '{}'::jsonb)"))
            .isInstanceOf(SQLException.class).hasMessageContaining("raw");
    }

    @Test
    void anIngestedTicketWithoutASealedHash_isRefused() throws Exception {
        insertTicket(ID, "RUNNING", running(HOST_A, 1), 1);

        assertThatThrownBy(() -> sql("UPDATE tickets SET state = 'INGESTED', state_detail = '{\"hash\":\"h\"}'::jsonb WHERE id = '" + ID + "'"))
            .isInstanceOf(SQLException.class).hasMessageContaining("tickets_ingested_has_sealed_hash");
    }

    @Test
    void aBundleWithoutBytes_isRefused_anArchiveTombstoneIsNot() throws Exception {
        assertThatThrownBy(() -> sql("INSERT INTO blobs(sha256, content, size, last_ref_at, kind) VALUES ('a', NULL, 0, now(), 'bundle')"))
            .isInstanceOf(SQLException.class).hasMessageContaining("blobs_bytes_null_only_in_an_archive_tombstone");

        sql("INSERT INTO blobs(sha256, content, size, last_ref_at, kind, deleted_at) VALUES ('b', NULL, 0, now(), 'archive', now())");

        assertThat(query("SELECT count(*) FROM blobs WHERE sha256 = 'b'")).isEqualTo("1");
    }
}
