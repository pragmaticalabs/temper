package org.pragmatica.temper.v2.temperd.agents;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.temperd.rows.Archives;
import org.pragmatica.temper.v2.temperd.rows.Blobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.io.TimeSpan.timeSpan;

/// ArchiveExpiryTest (C-LOGLANE v4 1.1): retention of an archive nulls its row's `tar` and sets `expired_at`, and the row stays; a second
/// expiry changes nothing; an archive that was not expired keeps its bytes. Retention of bundles deletes the bundle row ([Blobs#expire])
/// and touches no archive.
class ArchiveExpiryTest extends IngestTestBase {
    private static final Instant CUTOFF = Instant.now().minus(30, ChronoUnit.DAYS);

    private byte[] arrangeIngested() throws Exception {
        var archive = archive();
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", archive);

        arrangeSealed(record);
        assertThat(upload(record, archive).statusCode()).isEqualTo(201);
        sql("UPDATE tickets SET submitted_at = now() - interval '400 days' WHERE id = '" + ID + "'");
        return archive;
    }

    @Test
    void anExpiredArchive_keepsItsRow_withTarNull_andExpiredAtSet() throws Exception {
        arrangeIngested();
        var connector = connector();

        Archives.expire(connector, CUTOFF).await(timeSpan(15).seconds()).unwrap();
        var expiredAt = query("SELECT expired_at::text FROM archives WHERE id = '" + ID + "'");
        Archives.expire(connector, CUTOFF).await(timeSpan(15).seconds()).unwrap();

        assertThat(query("SELECT (tar IS NULL)::text || '/' || (expired_at IS NOT NULL) FROM archives WHERE id = '" + ID + "'")).isEqualTo("true/true");
        assertThat(query("SELECT count(*) FROM archives")).as("the row stays").isEqualTo("1");
        assertThat(query("SELECT expired_at::text FROM archives WHERE id = '" + ID + "'")).as("a second expiry changes nothing").isEqualTo(expiredAt);
    }

    @Test
    void aLiveArchive_keepsItsBytes_andBundleRetentionDeletesOnlyTheBundle() throws Exception {
        var archive = arrangeIngested();
        var bundleSha = ingest(SUBMIT_KEY, "bundle bytes".getBytes()).body();
        sql("UPDATE blobs SET last_ref_at = now() - interval '400 days'");

        Blobs.expire(connector(), CUTOFF).await(timeSpan(15).seconds()).unwrap();

        assertThat(query("SELECT count(*) FROM blobs WHERE sha256 = '" + bundleSha + "'")).as("the bundle row is deleted").isEqualTo("0");
        assertThat(query("SELECT encode(sha256(tar), 'hex') FROM archives WHERE id = '" + ID + "'")).isEqualTo(sha256(archive));
    }

    /// Row 4c (delta-log-laneclose 1.3): an expired archive reads as `tar` NULL with `expired_at` set, which the log route answers
    /// `410 log-expired(<expired_at>)`. That route is WP-LOGLANE's (its M6 test pins the 410); here the pinned condition is the row the route
    /// reads, and that the record stays served (retention touches the archive only).
    @Test
    void anExpiredArchive_readsAsRow4c_andTheRecordStillReads() throws Exception {
        arrangeIngested();

        Archives.expire(connector(), CUTOFF).await(timeSpan(15).seconds()).unwrap();

        assertThat(query("SELECT coalesce(tar::text, 'null') || '/' || (expired_at IS NOT NULL) FROM archives WHERE id = '" + ID + "'"))
                .as("row 4c: tar NULL and expired_at set").isEqualTo("null/true");
        assertThat(get(SUBMIT_KEY, "/api/v1/records/" + ID).statusCode()).as("the record is not retention's").isEqualTo(200);
    }

    /// No re-insert (1.1): the second ingest of an id changes no row, an expired one included: it stays expired, with its `expired_at`.
    @Test
    void aSecondIngest_leavesTheRowUnchanged_theExpiredOneStaysExpired() throws Exception {
        var archive = arrangeIngested();
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", archive);
        var live = query("SELECT md5(tar) FROM archives WHERE id = '" + ID + "'");

        assertThat(upload(record, archive).statusCode()).as("the second ingest of a live archive is a repeat").isEqualTo(200);
        assertThat(query("SELECT md5(tar) FROM archives WHERE id = '" + ID + "'")).isEqualTo(live);

        Archives.expire(connector(), CUTOFF).await(timeSpan(15).seconds()).unwrap();
        var expiredAt = query("SELECT expired_at::text FROM archives WHERE id = '" + ID + "'");

        assertThat(upload(record, archive).statusCode()).as("the second ingest of an expired archive is a repeat").isEqualTo(200);
        assertThat(query("SELECT count(*) FROM archives")).isEqualTo("1");
        assertThat(query("SELECT (tar IS NULL)::text || '/' || expired_at::text FROM archives WHERE id = '" + ID + "'"))
                .as("stays expired, same expired_at").isEqualTo("true/" + expiredAt);
    }
}
