package org.pragmatica.temper.v2.temperd.agents;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.temperd.rows.Archives;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.io.TimeSpan.timeSpan;

/// TicketLogAnswerTableTest (delta-log-laneclose 1.3, Invariant G): one fixture per row of the answer table of `GET /api/v1/tickets/{id}/log`,
/// the two `LOST` states included. Red if any row gives another status or another reason. MARKED GUESS (G4): the two headers of row 4h
/// are not asserted, the slice router has no response-header seam on a success answer.
class TicketLogAnswerTableTest extends TicketLogTestBase {
    // Ticket ids are 12 characters of [0-9a-z] (TicketId); a malformed id is refused before the table, as on the ticket GET.
    private static final String SEALED = "SEALED";

    private void answers(String id, int status, String reason) throws Exception {
        var answer = log(id);

        assertThat(answer.statusCode()).as(id).isEqualTo(status);
        assertThat(answer.body()).as(id).contains(reason);
    }

    private void sealedByController(String id, String verdict) throws Exception {
        insertTicket(id, SEALED, "{\"verdict\":\"" + verdict + "\",\"at\":\"2026-12-03T10:00:00Z\"}", 1);
    }

    @Test
    void row1_noTicket_is404UnknownTicket() throws Exception {
        answers("nosuch000000", 404, "unknown-ticket");
    }

    @Test
    void row2_sealedByTheController_is404NoRecordNamingTheState() throws Exception {
        sealedByController("cancelled000", "CANCELLED");
        sealedByController("expired00000", "EXPIRED");
        sealedByController("lostunknown0", "LOST(agent-unknown)");
        sealedByController("lostretired0", "LOST(host-retired)");
        sql("INSERT INTO refusals(id, lane, spec, source, reason, refused_at) VALUES ('refused00000', 'main', '{}'::jsonb, 'source-sha256',"
            + " 'budget-over-score-bound', now())");

        answers("cancelled000", 404, "no-record(CANCELLED)");
        answers("expired00000", 404, "no-record(EXPIRED)");
        answers("lostunknown0", 404, "no-record(LOST(agent-unknown))");
        answers("lostretired0", 404, "no-record(LOST(host-retired))");
        answers("refused00000", 404, "no-record(REFUSED");
    }

    @Test
    void row3_notYetIngested_is409NotIngestedNamingTheState() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("waiting00000", "WAITING", "{}", 0);
        insertTicket("offered00000", "OFFERED", offered(HOST_A, 1, 1, 0), 1);
        insertTicket("running00000", "RUNNING", running(HOST_A, 1), 1);
        insertTicket("sealedonhost", "RUNNING", running(HOST_A, 1), 1);
        sql("UPDATE tickets SET sealed_hash = repeat('a', 64) WHERE id = 'sealedonhost'");

        answers("waiting00000", 409, "not-ingested(WAITING)");
        answers("offered00000", 409, "not-ingested(OFFERED");
        answers("running00000", 409, "not-ingested(RUNNING");
        answers("sealedonhost", 409, "not-ingested(SEALED)");
    }

    @Test
    void row4a_aHashMismatch_is500RecordChainBroken() throws Exception {
        arrangeIngested();
        sql("UPDATE records SET raw = convert_to(replace(convert_from(raw, 'UTF8'), 'agent-1', 'agent-2'), 'UTF8') WHERE id = '" + ID + "'");

        answers(ID, 500, "record-chain-broken(");
    }

    @Test
    void row4a_aRecordWithNoArchiveField_is500RecordChainBroken() throws Exception {
        arrangeIngested();
        var changed = query("SELECT convert_from(raw, 'UTF8') FROM records WHERE id = '" + ID + "'").replace("\"archive\":", "\"archivx\":");
        var hash = hashOf(changed);

        sql("UPDATE records SET raw = convert_to('" + changed + "', 'UTF8'), hash = '" + hash + "' WHERE id = '" + ID + "'");
        sql("UPDATE tickets SET sealed_hash = '" + hash + "' WHERE id = '" + ID + "'");

        answers(ID, 500, "record-chain-broken(");
    }

    @Test
    void row4a_noRecordsRow_is500RecordChainBroken() throws Exception {
        arrangeIngested();
        sql("DELETE FROM archives WHERE id = '" + ID + "'");
        sql("DELETE FROM records WHERE id = '" + ID + "'");

        answers(ID, 500, "record-chain-broken(");
    }

    @Test
    void row4c_anExpiredArchive_is410LogExpired() throws Exception {
        arrangeIngested();
        sql("UPDATE tickets SET submitted_at = now() - interval '400 days' WHERE id = '" + ID + "'");
        Archives.expire(connector(), Instant.now().minus(30, ChronoUnit.DAYS)).await(timeSpan(15).seconds()).unwrap();

        answers(ID, 410, "log-expired(");
    }

    @Test
    void row4d_noArchiveRow_is500ArchiveMissing() throws Exception {
        arrangeIngested();
        sql("DELETE FROM archives WHERE id = '" + ID + "'");

        answers(ID, 500, "archive-missing");
    }

    @Test
    void row4e_anArchiveThatDoesNotMatchItsHash_is500ArchiveCorrupt() throws Exception {
        arrangeIngested();
        sql("UPDATE archives SET tar = set_byte(tar, 600, get_byte(tar, 600) # 1) WHERE id = '" + ID + "'");

        answers(ID, 500, "archive-corrupt");
    }

    @Test
    void row4f_aTarWithoutLog_is500RecordChainBroken() throws Exception {
        arrangeIngested();
        var members = new LinkedHashMap<String, byte[]>();

        members.put("report.xml", TestArchive.REPORT.getBytes());
        rewriteArchive(tar(members));

        answers(ID, 500, "record-chain-broken(");
    }

    @Test
    void row4f_aLogOverTwoMiB_is500RecordChainBroken() throws Exception {
        arrangeIngested();
        rewriteArchive(tarOfLog((2 << 20) + 1));

        answers(ID, 500, "record-chain-broken(");
    }

    @Test
    void row4h_otherwise_is200AndTheBodyIsTheLogMember() throws Exception {
        arrangeIngested();

        var answer = log(ID);

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body()).isEqualTo(TestArchive.LOG);
    }
}
