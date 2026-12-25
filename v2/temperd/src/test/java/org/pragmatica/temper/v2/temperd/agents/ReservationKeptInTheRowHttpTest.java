package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// temper#598 at the store: the reservation is in the host's row and nowhere else, so a controller that starts with that row goes on with it, a poll of the same host replaces
/// its report and keeps it, and it ends with its ticket. Hosts have `H` 1000; the head needs 900.
class ReservationKeptInTheRowHttpTest extends AgentsTestBase {
    private static final String HEAD = "head00000000";
    private static final String SMALL = "small0000000";
    private static final String HOLD = "SELECT coalesce(report->'hold'->>'ticket', 'none') || '|' || coalesce(report->'hold'->>'since', '-') FROM hosts WHERE name = '" + HOST_A + "'";

    private void queue() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        insertTicket(HEAD, "WAITING", "{}", 0);
        insertTicket(SMALL, "WAITING", "{}", 0);
        sql("UPDATE tickets SET budget = 900, priority = 9 WHERE id = '" + HEAD + "'");
        sql("UPDATE tickets SET budget = 10 WHERE id = '" + SMALL + "'");
    }

    private List<String> offers(String host, long free) throws Exception {
        var response = post(host, pollFree(1, free, List.of()));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return answer(response).offers().stream().map(offer -> offer.id().value()).toList();
    }

    /// `pollFree` reports an `H` equal to its free where that is above 100; the first poll of each host sets the row's report.
    @Test
    void thePollsOfTheSameHost_keepTheReservationAndItsFirstTime_whileAnotherHostHasMoreFree() throws Exception {
        queue();

        assertThat(offers(HOST_A, 50)).isEmpty();

        var first = query(HOLD);

        assertThat(first).startsWith(HEAD + "|2");
        assertThat(offers(HOST_B, 500)).as("the other host is not held").containsExactly(SMALL);
        sql("UPDATE tickets SET state = 'WAITING', state_detail = '{}' WHERE id = '" + SMALL + "'");
        assertThat(offers(HOST_A, 60)).as("held at the second poll too").isEmpty();
        assertThat(query(HOLD)).isEqualTo(first);
    }

    /// Two hosts have one free, so only the row can say which is held: B, the second by name and in no way the better one. That is what a controller finds after a restart.
    @Test
    void aReservationFoundInTheRow_isKept_byAControllerThatNeverTookIt() throws Exception {
        queue();
        offers(HOST_B, 50);
        sql("DELETE FROM tickets WHERE id = '" + SMALL + "'");
        offers(HOST_A, 50);
        sql("UPDATE hosts SET report = report - 'hold' - 'reserving'");
        sql("UPDATE hosts SET report = report || '{\"reserving\":true,\"hold\":{\"ticket\":\"" + HEAD + "\",\"since\":\"2026-12-01T10:00:00Z\"}}' WHERE name = '" + HOST_B + "'");
        insertTicket("other0000000", "WAITING", "{}", 0);

        assertThat(offers(HOST_B, 50)).as("B is held for the head").isEmpty();
        assertThat(query(HOLD.replace(HOST_A, HOST_B))).isEqualTo(HEAD + "|2026-12-01T10:00:00Z");
        assertThat(offers(HOST_A, 50)).as("A is not").containsExactly("other0000000");
    }

    @Test
    void theReservation_isGoneFromTheRow_atTheNextPoll_afterItsTicketWasSealed_lapsedOrStartedElsewhere() throws Exception {
        queue();

        for (var end : List.of("deadline = now() - interval '1 second'",
                               "state = 'RUNNING', state_detail = '" + running(HOST_B, 1) + "'",
                               "state = 'SEALED', state_detail = '{\"verdict\":\"CANCELLED\",\"at\":\"2026-12-01T10:00:00Z\"}'")) {
            sql("UPDATE tickets SET state = 'WAITING', state_detail = '{}', deadline = now() + interval '1 hour'");
            assertThat(offers(HOST_A, 50)).as("control, before %s", end).isEmpty();
            assertThat(query(HOLD)).startsWith(HEAD);

            sql("UPDATE tickets SET " + end + " WHERE id = '" + HEAD + "'");

            assertThat(offers(HOST_A, 50)).as(end).containsExactly(SMALL);
            assertThat(query(HOLD)).as(end).isEqualTo("none|-");
        }
    }

    /// The candidate read stops at `SCAN_CAP` rows of the order, and the old ticket stands behind twice as many raised ones: it is read on its own.
    @Test
    void anOldTicketFarDownTheOrder_holdsItsHost() throws Exception {
        queue();
        sql("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, dedup_key, last_seq, state, state_detail, lane) SELECT 'raised' || lpad(n::text, 6, '0'), t.spec, 7, "
            + "t.submitted_at, t.deadline, 40, t.source, t.dedup_key || n, 0, 'WAITING', '{}', t.lane FROM tickets t, generate_series(1, " + 2 * PollTransaction.SCAN_CAP + ") n WHERE t.id = '" + SMALL + "'");
        sql("UPDATE tickets SET priority = 0 WHERE id = '" + HEAD + "'");

        assertThat(offers(HOST_A, 50)).as("control: not old yet").hasSize(1);

        sql("UPDATE tickets SET state = 'WAITING', state_detail = '{}'");
        sql("UPDATE tickets SET submitted_at = now() - interval '61 minutes' WHERE id = '" + HEAD + "'");

        assertThat(offers(HOST_A, 50)).isEmpty();
        assertThat(query(HOLD)).startsWith(HEAD);
    }
}
