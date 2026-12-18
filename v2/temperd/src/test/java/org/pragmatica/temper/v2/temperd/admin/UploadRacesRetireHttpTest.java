package org.pragmatica.temper.v2.temperd.admin;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.Test;

import static org.pragmatica.temper.v2.temperd.admin.RaceTickets.ticketOf;
import static org.pragmatica.temper.v2.temperd.admin.Together.together;
import static org.assertj.core.api.Assertions.assertThat;


/// S3 Invariant B, "Retire stops a live host's work", with the record upload and the retire driven at once: every round has
/// `UPLOADS` `RUNNING` tickets of host-a, then, in one burst, one upload per ticket and the retire of host-a, through real HTTP.
/// Whichever takes the host row first, every ticket ends in one of the two serial outcomes and the answer agrees with the row: the
/// upload came first (`201`), the row is `INGESTED` and its record is stored; or the retire came first (`410`), the row is
/// `SEALED(LOST(host-retired))` and no record is stored. Never a stored record of a ticket the retire sealed lost.
class UploadRacesRetireHttpTest extends AdminTestBase {
    private static final int UPLOADS = 8;
    private static final int ROUNDS = 25;
    private static final String INGESTED = "INGESTED//1";
    private static final String LOST = "SEALED/LOST(host-retired)/0";

    @Test
    void upload_racingTheRetireOfItsHost_isIngestedBeforeOrRefusedAfter_neverStoredOnALostTicket() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        for (var round = 0; round < ROUNDS; round++) {
            raceRound(String.format("up%02d", round));
        }
    }

    private void raceRound(String round) throws Exception {
        sql("UPDATE hosts SET state = 'ACTIVE' WHERE name = '" + HOST_A + "'");
        var ids = runningIds(round);
        for (var id : ids) {
            stateSealed(HOST_A, 1, id, recordJson(id, HOST_A, 1));
        }
        var calls = new ArrayList<Callable<HttpResponse<String>>>();

        calls.add(() -> admin("/api/v1/hosts/" + HOST_A + "/retire?cause=service", OPS_KEY));
        ids.forEach(id -> calls.add(() -> upload(HOST_A, id, recordJson(id, HOST_A, 1))));
        var answers = together(calls);

        assertThat(answers.get(0).statusCode()).as("round %s: the retire", round).isEqualTo(200);
        for (var index = 0; index < ids.size(); index++) {
            assertOneSerialOutcome(round,
                                   ids.get(index),
                                   answers.get(index + 1).statusCode());
        }
    }

    private void assertOneSerialOutcome(String round, String id, int status) throws SQLException {
        assertThat(status).as("round %s, ticket %s: the upload", round, id).isIn(201, 410);
        assertThat(outcome(id)).as("round %s, ticket %s, upload answered %s", round, id, status)
                  .isEqualTo(status == 201
                             ? INGESTED
                             : LOST);
    }

    private List<String> runningIds(String round) throws Exception {
        var ids = new ArrayList<String>();

        for (var index = 0; index < UPLOADS; index++) {
            ids.add(ticketOf(round, index));
            insertTicket(ticketOf(round, index), "RUNNING", running(HOST_A, 1), 1);
        }

        return ids;
    }

    /// The row's state and, for a `SEALED` row, its verdict, then the number of records stored for the ticket. An `INGESTED` row carries the verdict stored at its seal too (C-445-1);
    /// this check is of which way the race went, so it names a verdict only where the retire wrote one.
    private String outcome(String id) throws SQLException {
        return query("SELECT state || '/' || CASE WHEN state = 'SEALED' THEN coalesce(state_detail->>'verdict', '') ELSE '' END || '/'"
                    + " || (SELECT count(*) FROM records WHERE records.id = tickets.id) FROM tickets WHERE id = '" + id
                    + "'");
    }
}
