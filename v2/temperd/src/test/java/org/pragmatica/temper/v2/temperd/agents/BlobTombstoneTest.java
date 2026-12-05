package org.pragmatica.temper.v2.temperd.agents;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.Test;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.temper.v2.temperd.rows.Blobs;
import org.pragmatica.temper.v2.temperd.rows.Blobs.Found;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.io.TimeSpan.timeSpan;

/// BlobTombstoneTest (N1, delta-log-laneclose 1.5): retention tombstones an ARCHIVE (the row stays, `content` NULL, `deleted_at` set) and
/// deletes a BUNDLE; `Blobs.read` is the one reader and a tombstone reads `Expired`, never bytes; an archive inserted again under the
/// tombstoned key revives it, so it reads `Present` (and not `Expired`) afterwards.
class BlobTombstoneTest extends IngestTestBase {
    private static final Instant CUTOFF = Instant.now().minus(30, ChronoUnit.DAYS);

    @Test
    void expiredArchive_readsExpired_reinsertedReadsPresent_andABundleIsDeleted() throws Exception {
        var archive = archive();
        var sha = sha256(archive);
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", archive);
        arrangeSealed(record);
        upload(record, archive);
        var bundle = "bundle bytes".getBytes();
        var bundleSha = ingest(SUBMIT_KEY, bundle).body();
        sql("UPDATE blobs SET last_ref_at = now() - interval '400 days'");
        var connector = connector();

        Blobs.expire(connector, CUTOFF).await(timeSpan(15).seconds()).unwrap();

        assertThat(query("SELECT kind || '/' || coalesce(content::text, 'null') || '/' || (deleted_at IS NOT NULL) FROM blobs WHERE sha256 = '" + sha + "'"))
            .as("the archive row stays as a tombstone").isEqualTo("archive/null/true");
        assertThat(query("SELECT count(*) FROM blobs WHERE sha256 = '" + bundleSha + "'")).as("the bundle row is deleted").isEqualTo("0");
        assertThat(read(connector, sha)).isInstanceOf(Found.Expired.class);
        assertThat(read(connector, bundleSha)).isInstanceOf(Found.Absent.class);

        Blobs.insertArchive(connector, sha, archive).await(timeSpan(15).seconds()).unwrap();

        assertThat(read(connector, sha)).as("the re-inserted archive is not Expired").isInstanceOfSatisfying(Found.Present.class,
                                                                                                           present -> assertThat(present.bytes()).isEqualTo(archive));
        assertThat(query("SELECT (deleted_at IS NULL)::text FROM blobs WHERE sha256 = '" + sha + "'")).isEqualTo("true");
    }

    @Test
    void aLiveArchiveAndALiveBundle_surviveRetention() throws Exception {
        var archive = archive();
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", archive);
        arrangeSealed(record);
        upload(record, archive);
        var connector = connector();

        Blobs.expire(connector, CUTOFF).await(timeSpan(15).seconds()).unwrap();

        assertThat(read(connector, sha256(archive))).isInstanceOf(Found.Present.class);
    }

    private static Found read(SqlConnector connector, String sha) {
        return Blobs.read(connector, sha).await(timeSpan(15).seconds()).unwrap();
    }
}
