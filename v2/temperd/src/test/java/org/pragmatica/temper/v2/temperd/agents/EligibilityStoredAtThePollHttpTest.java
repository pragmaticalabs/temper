package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V277-R1 item 2 at the store: the poll writes the two times the `slot-unfilled` alarm reads. An offer that lapsed returns to `WAITING` with the time of
/// the poll that returned it (`state_detail.at`, the ticket's `eligible_since`); the poll of a host a reservation holds stores its time in the host's report.
class EligibilityStoredAtThePollHttpTest extends AgentsTestBase {
    @Test
    void anOfferThatLapsed_returnsToWaitingWithTheTimeOfThePollThatReturnedIt() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        insertTicket("t00000000001", "OFFERED", offered(HOST_B, 1, 1, 60), 1);

        post(HOST_A, pollFree(1, 0, List.of()));

        assertThat(query("SELECT state FROM tickets WHERE id = 't00000000001'")).isEqualTo("WAITING");
        assertThat(query("SELECT extract(epoch FROM now() - (state_detail->>'at')::timestamptz) < 30 FROM tickets WHERE id = 't00000000001'"))
            .as("eligible since the poll, not the offer made 60 s ago").isEqualTo("t");
    }

    @Test
    void aPollOfAHostAReservationHolds_storesItsTimeInTheReport() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("t00000000001", "WAITING", "{}", 0);
        sql("UPDATE tickets SET budget = 500");

        post(HOST_A, pollFree(1, 100, List.of()));

        assertThat(query("SELECT report::text LIKE '%reserved_at%' FROM hosts WHERE name = '" + HOST_A + "'")).as("the head (500) is wider than free (100) and fits H_nominal (1000)").isEqualTo("t");
    }
}
