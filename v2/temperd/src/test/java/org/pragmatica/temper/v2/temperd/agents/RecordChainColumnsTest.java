package org.pragmatica.temper.v2.temperd.agents;

import java.sql.SQLException;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The schema half of C-LOGLANE RP-B (delta-log-laneclose 5): each constraint refuses its failure input by its own name, so a refusal for
/// another reason (a missing column) is not taken for the guard. `records.raw` is NOT NULL with no default; an `INGESTED` ticket has a
/// `sealed_hash`; an `archives` row has `tar` NULL exactly when it is expired; `records` holds no second copy of the record (no `body` column).
class RecordChainColumnsTest extends IngestTestBase {
    @Test
    void aRecordWithoutRawBytes_isRefused() throws Exception {
        insertTicket(ID, "RUNNING", running(HOST_A, 1), 1);

        assertThatThrownBy(() -> sql("INSERT INTO records(id, hash) VALUES ('" + ID + "', 'h')"))
            .isInstanceOf(SQLException.class).hasMessageContaining("raw");
    }

    @Test
    void anIngestedTicketWithoutASealedHash_isRefused() throws Exception {
        insertTicket(ID, "RUNNING", running(HOST_A, 1), 1);

        assertThatThrownBy(() -> sql("UPDATE tickets SET state = 'INGESTED', state_detail = '{\"hash\":\"h\"}'::jsonb WHERE id = '" + ID + "'"))
            .isInstanceOf(SQLException.class).hasMessageContaining("tickets_ingested_has_sealed_hash");
    }

    @Test
    void anArchiveRow_hasTarNullExactlyWhenExpired() throws Exception {
        sql("INSERT INTO records(id, hash, raw) VALUES ('" + ID + "', 'h', 'x'::bytea)");

        assertThatThrownBy(() -> sql("INSERT INTO archives(id, tar) VALUES ('" + ID + "', NULL)"))
            .isInstanceOf(SQLException.class).hasMessageContaining("archives_tar_null_iff_expired");
        assertThatThrownBy(() -> sql("INSERT INTO archives(id, tar, expired_at) VALUES ('" + ID + "', 'x'::bytea, now())"))
            .isInstanceOf(SQLException.class).hasMessageContaining("archives_tar_null_iff_expired");

        sql("INSERT INTO archives(id, tar, expired_at) VALUES ('" + ID + "', NULL, now())");

        assertThat(query("SELECT count(*) FROM archives")).isEqualTo("1");
    }

    @Test
    void recordsHoldNoSecondCopyOfTheRecord() throws Exception {
        assertThat(query("SELECT string_agg(column_name, ',' ORDER BY column_name) FROM information_schema.columns"
                         + " WHERE table_name = 'records' AND table_schema = current_schema()")).isEqualTo("hash,id,raw");
    }
}
