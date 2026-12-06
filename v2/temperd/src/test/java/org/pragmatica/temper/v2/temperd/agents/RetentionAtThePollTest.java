package org.pragmatica.temper.v2.temperd.agents;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// Retention at the poll (D:1498, row T1; round 1 F2): there is no timer. The first poll after each clock hour runs retention, under a
/// guard row (`retention_runs`) that two concurrent polls cannot both pass. What retention does: an archive of a ticket older than the
/// period has its `tar` nulled (row stays), a bundle not referenced since the period is deleted; anything younger stays.
/// An hour boundary that falls inside a test makes "once per hour" false by construction, so such a run is skipped, not failed.
class RetentionAtThePollTest extends IngestTestBase {
    private static final String RUNS = "SELECT coalesce(max(runs), 0) FROM retention_runs";
    private static final String LIVE_ARCHIVES = "SELECT count(*) FROM archives WHERE tar IS NOT NULL";
    private Instant hourAtStart;

    /// An ingested ticket whose archive is old. No poll is made here, so the first poll of the test is the first poll of the controller.
    private void arrangeOldArchive() throws Exception {
        var archive = archive();
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", archive);

        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket(ID, "RUNNING", running(HOST_A, 1), 1);
        stateSealed(HOST_A, 1, ID, record);
        assertThat(upload(record, archive).statusCode()).isEqualTo(201);
        sql("UPDATE tickets SET submitted_at = now() - interval '400 days' WHERE id = '" + ID + "'");
        hourAtStart = Instant.now().truncatedTo(ChronoUnit.HOURS);
    }

    private String oldBundle(String content) throws Exception {
        var sha = ingest(SUBMIT_KEY, content.getBytes()).body();

        sql("UPDATE blobs SET last_ref_at = now() - interval '400 days' WHERE sha256 = '" + sha + "'");
        return sha;
    }

    private String bundles(String sha) throws Exception {
        return query("SELECT count(*) FROM blobs WHERE sha256 = '" + sha + "'");
    }

    private void assertSameHour() {
        assumeTrue(hourAtStart.equals(Instant.now().truncatedTo(ChronoUnit.HOURS)), "an hour boundary fell inside the test");
    }

    @Test
    void aPollAfterTheHourBoundary_runsRetentionOnce_aSecondPollInTheHourDoesNot() throws Exception {
        arrangeOldArchive();
        var old = oldBundle("old bundle");
        var young = ingest(SUBMIT_KEY, "young bundle".getBytes()).body();

        post(HOST_A, poll(1, List.of()));

        assertThat(query(LIVE_ARCHIVES)).as("the old archive is expired by the first poll").isEqualTo("0");
        assertThat(query("SELECT count(*) FROM archives")).as("its row stays").isEqualTo("1");
        assertThat(bundles(old)).as("the old bundle is deleted").isEqualTo("0");
        assertThat(bundles(young)).as("a young bundle stays").isEqualTo("1");
        assertThat(query(RUNS)).isEqualTo("1");

        var later = oldBundle("another old bundle");
        post(HOST_A, poll(1, List.of()));

        assertThat(bundles(later)).as("a second poll in the same hour does not run retention").isEqualTo("1");
        assertThat(query(RUNS)).isEqualTo("1");

        sql("UPDATE retention_runs SET hour_start = hour_start - interval '1 hour'");
        post(HOST_A, poll(1, List.of()));

        assertThat(bundles(later)).as("the first poll of the next hour runs it again").isEqualTo("0");
        assertThat(query(RUNS)).isEqualTo("2");
        assertSameHour();
    }

    @Test
    void polls_atOnce_runRetentionOnce() throws Exception {
        arrangeOldArchive();

        var answers = postTogether(Collections.nCopies(8, HOST_A), Collections.nCopies(8, poll(1, List.of())));

        assertThat(answers).extracting(response -> response.statusCode()).containsOnly(200);
        assertThat(query(LIVE_ARCHIVES)).isEqualTo("0");
        assertThat(query(RUNS)).as("one run for eight concurrent polls").isEqualTo("1");
        assertSameHour();
    }

    @Test
    void aYoungArchive_staysLive() throws Exception {
        arrangeOldArchive();
        sql("UPDATE tickets SET submitted_at = now() WHERE id = '" + ID + "'");

        post(HOST_A, poll(1, List.of()));

        assertThat(query(LIVE_ARCHIVES)).isEqualTo("1");
        assertThat(query(RUNS)).as("retention ran and found nothing due").isEqualTo("1");
    }

    /// FER (degrade forward) at the poll: a retention that fails does not fail the poll that triggered it. The guard moves with the
    /// deletes in one transaction, so a failed run is not counted and the next poll retries it.
    @Test
    void aFailingRetention_doesNotFailThePoll_andIsRetriedAtTheNext() throws Exception {
        arrangeOldArchive();
        sql("ALTER TABLE archives ADD CONSTRAINT never_expires CHECK (false) NOT VALID");

        var failed = post(HOST_A, poll(1, List.of()));

        assertThat(failed.statusCode()).as("the poll is answered").isEqualTo(200);
        assertThat(answer(failed).answerSeq()).isEqualTo(1L);
        assertThat(query(LIVE_ARCHIVES)).as("nothing expired").isEqualTo("1");
        assertThat(query(RUNS)).as("the failed run is not counted").isEqualTo("0");

        sql("ALTER TABLE archives DROP CONSTRAINT never_expires");
        post(HOST_A, poll(1, List.of()));

        assertThat(query(LIVE_ARCHIVES)).as("the next poll retries").isEqualTo("0");
        assertThat(query(RUNS)).isEqualTo("1");
    }
}
