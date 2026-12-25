package org.pragmatica.temper.v2.temperd.agents;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// #583: `GET /api/v1/tickets/{id}/reports` serves the `reports.xml` of the archive the log route reads, by the same answer table. The archive's
/// own checks are the log's (`TicketLogAnswerTableTest` has a fixture per row); here one row of each kind shows the table is the same one.
class TicketReportsRouteTest extends TicketLogTestBase {
    private static final String REPORTS = "<reports>\n<report path=\"a/TEST-a.ATest.xml\">\n<testsuite><failure>é</failure></testsuite>\n</report>\n</reports>\n";

    private HttpResponse<String> reports(String id) throws Exception {
        return get(SUBMIT_KEY, "/api/v1/tickets/" + id + "/reports");
    }

    private void arrangeReports(String reports) throws Exception {
        var members = new LinkedHashMap<String, byte[]>();

        members.put("log", TestArchive.LOG.getBytes(StandardCharsets.UTF_8));
        members.put("reports.xml", reports.getBytes(StandardCharsets.UTF_8));
        archive = tar(members);
        record = sealedRecord(ID, HOST_A, 1, "agent-1", archive);
        arrangeSealed(record);
        assertThat(upload(record, archive).statusCode()).isEqualTo(201);
    }

    @Test
    void anIngestedTicket_is200AndTheBodyIsTheReportsMember() throws Exception {
        arrangeReports(REPORTS);

        var answer = reports(ID);

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body()).isEqualTo(REPORTS);
        assertThat(log(ID).body()).isEqualTo(TestArchive.LOG);
    }

    /// The log is at most 2 MiB; the reports take the rest of an archive of 15 MiB, so their answer is far larger than any the route served before.
    @Test
    void reportsNearTheArchivesBound_areServedWhole() throws Exception {
        var large = "<reports>\n" + "x".repeat(12 << 20) + "</reports>\n";

        arrangeReports(large);

        var answer = reports(ID);

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body().equals(large)).as("all " + large.length() + " characters, got " + answer.body().length()).isTrue();
    }

    @Test
    void anArchiveWithoutReports_is500RecordChainBrokenNamingTheMember() throws Exception {
        arrangeIngested();

        var answer = reports(ID);

        assertThat(answer.statusCode()).isEqualTo(500);
        assertThat(answer.body()).contains("record-chain-broken(").contains("reports.xml");
    }

    @Test
    void theOtherRows_answerAsTheLogRouteDoes() throws Exception {
        insertTicket("waiting00000", "WAITING", "{}", 0);

        assertThat(reports("nosuch000000").statusCode()).isEqualTo(404);
        assertThat(reports("nosuch000000").body()).contains("unknown-ticket");
        assertThat(reports("waiting00000").statusCode()).isEqualTo(409);
        assertThat(reports("waiting00000").body()).contains("not-ingested(WAITING)");
    }

    @Test
    void anArchiveThatDoesNotMatchItsHash_is500ArchiveCorrupt() throws Exception {
        arrangeReports(REPORTS);
        sql("UPDATE archives SET tar = set_byte(tar, 600, get_byte(tar, 600) # 1) WHERE id = '" + ID + "'");

        assertThat(reports(ID).statusCode()).isEqualTo(500);
        assertThat(reports(ID).body()).contains("archive-corrupt");
    }

    @Test
    void aCallerWithoutAKey_isRefused() throws Exception {
        arrangeReports(REPORTS);

        assertThat(get("no-such-key", "/api/v1/tickets/" + ID + "/reports").statusCode()).isEqualTo(401);
    }
}
