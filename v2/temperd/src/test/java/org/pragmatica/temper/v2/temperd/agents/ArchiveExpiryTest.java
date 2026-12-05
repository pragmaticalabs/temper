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
        return archive;
    }

    @Test
    void anExpiredArchive_keepsItsRow_withTarNull_andExpiredAtSet() throws Exception {
        arrangeIngested();
        var connector = connector();

        Archives.expire(connector, ID).await(timeSpan(15).seconds()).unwrap();
        var expiredAt = query("SELECT expired_at::text FROM archives WHERE id = '" + ID + "'");
        Archives.expire(connector, ID).await(timeSpan(15).seconds()).unwrap();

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
}
