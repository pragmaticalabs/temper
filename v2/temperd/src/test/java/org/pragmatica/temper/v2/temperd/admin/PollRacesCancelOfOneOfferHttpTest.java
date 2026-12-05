package org.pragmatica.temper.v2.temperd.admin;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import static org.pragmatica.temper.v2.temperd.admin.Together.together;
import static org.assertj.core.api.Assertions.assertThat;


/// S3 Invariant B, "offers are revocable", with the poll and the cancel driven at once: every round offers `OFFERS` tickets to
/// host-a, then, in one burst, host-a's poll accepts all of them while one cancel per ticket is sent, through real HTTP. Whichever
/// transaction takes a ticket row first, the ticket ends in one of the two serial outcomes and the answers agree with the row: the
/// cancel came first, the row is `SEALED(CANCELLED)` and the poll did not answer it `running`; or the accept came first, the row
/// is `RUNNING` with the cancel flagged and the poll answered it `running`. Without the ticket row `FOR UPDATE` of either side the
/// other's unguarded `UPDATE` overwrites the first (a cancelled ticket that runs, or a ran ticket sealed cancelled).
class PollRacesCancelOfOneOfferHttpTest extends AdminTestBase {
    private static final int OFFERS = 8;
    private static final int ROUNDS = 25;
    private static final String SEALED = "SEALED/CANCELLED";
    private static final String FLAGGED = "RUNNING/true";

    @Test
    void poll_racingTheSubmitCancel_endsInOneSerialOutcomePerTicket() throws Exception {
        raceRounds("sub", id -> "/api/v1/tickets/" + id + "/cancel?lane=lane-z", SUBMIT_KEY);
    }

    @Test
    void poll_racingTheAdminCancel_endsInOneSerialOutcomePerTicket() throws Exception {
        raceRounds("adm", id -> "/api/v1/admin/tickets/" + id + "/cancel?cause=ours", OPS_KEY);
    }

    private void raceRounds(String prefix, Function<String, String> cancelPath, String key) throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        for (var round = 0; round < ROUNDS; round++) {
            raceRound(prefix + String.format("%02d", round), cancelPath, key);
        }
    }

    private void raceRound(String round, Function<String, String> cancelPath, String key) throws Exception {
        var ids = offeredIds(round);
        var accepts = ids.stream().map(id -> accepted(id, 1)).toList();
        var calls = new ArrayList<Callable<HttpResponse<String>>>();

        calls.add(() -> poll(HOST_A, poll(1, accepts)));
        ids.forEach(id -> calls.add(() -> admin(cancelPath.apply(id), key)));
        var answers = together(calls);

        assertThat(answers).as("round %s", round).extracting(response -> response.statusCode()).containsOnly(200);
        var running = answer(answers.get(0)).running().stream().map(id -> id.value()).toList();

        for (var id : ids) {
            assertThat(outcome(id)).as("round %s, ticket %s, poll answered running: %s",
                                       round,
                                       id,
                                       running.contains(id))
                      .isEqualTo(running.contains(id)
                                 ? FLAGGED
                                 : SEALED);
        }
    }

    private List<String> offeredIds(String round) throws Exception {
        var ids = new ArrayList<String>();

        for (var index = 0; index < OFFERS; index++) {
            ids.add(ticketOf(round, index));
            insertTicket(ticketOf(round, index), "OFFERED", offered(HOST_A, 1, 1), 1);
            sql("UPDATE tickets SET lane = 'lane-z' WHERE id = '" + ticketOf(round, index) + "'");
        }

        return ids;
    }

    private String outcome(String id) throws SQLException {
        return query("SELECT state || '/' || coalesce(state_detail->>'verdict', state_detail->>'cancel_requested', '')"
                    + " FROM tickets WHERE id = '" + id
                    + "'");
    }

    /// A ticket id is exactly 12 of 0-9a-z: the round label (fixed width), the index, zero padding.
    private static String ticketOf(String round, int index) {
        return (round + index + "000000000000").substring(0, 12);
    }
}
