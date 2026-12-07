package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// S3 Invariant B, "Retire stops a live host's work", breaking input "`retire` of a host that still polls": the retired host's
/// poll is answered `410` and carries no offers; the transaction reads and writes nothing else (no `last_poll`, no answer
/// count, the waiting ticket stays `WAITING`, a late accept never reaches the CAS). The other host, polling the same queue,
/// is offered the ticket.
class RetiredPollGets410HttpTest extends AgentsTestBase {
    @Test
    void poll_ofRetiredHost_isGoneWithNoOffersAndNoWrites() throws Exception {
        insertHost(HOST_A, "RETIRED", 1);
        insertTicket("waiting00000", "WAITING", "{}", 0);
        insertTicket("offeredtoa00", "OFFERED", offered(HOST_A, 1, 1, 0), 1);

        var response = post(HOST_A, poll(1, List.of(accepted("offeredtoa00", 1))));

        assertThat(response.statusCode()).isEqualTo(410);
        assertThat(response.body()).doesNotContain("offers", "running");
        assertThat(query("SELECT state || '/' || last_seq FROM tickets WHERE id = 'waiting00000'")).isEqualTo("WAITING/0");
        assertThat(query("SELECT state FROM tickets WHERE id = 'offeredtoa00'")).as("the retired epoch's accept is not applied")
                                                                              .isEqualTo("OFFERED");
        assertThat(query("SELECT coalesce(last_poll::text, 'none') || '/' || answer_seq || '/' || state FROM hosts WHERE name = '"
                         + HOST_A + "'")).isEqualTo("none/0/RETIRED");
    }

    @Test
    void poll_ofLiveHostBesideRetiredOne_isOfferedTheWaitingTicket() throws Exception {
        insertHost(HOST_A, "RETIRED", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        insertTicket("waiting00000", "WAITING", "{}", 0);

        var response = post(HOST_B, poll(1, List.of()));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(answer(response).offers()).extracting(offer -> offer.id().value()).containsExactly("waiting00000");
    }
}
