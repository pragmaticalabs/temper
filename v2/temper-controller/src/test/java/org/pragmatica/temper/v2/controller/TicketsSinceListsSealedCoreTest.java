package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// A1 (L6) row of S3.md. Breaking input: a `since=` read over a mix of states: it lists sealed and ingested tickets as well as
/// live ones, oldest first, and nothing submitted before `since`. A list limited to live tickets would drop the sealed one. The
/// Terra IT `TicketsSinceListsSealedTest` is a later lane's.
class TicketsSinceListsSealedCoreTest {
    private static Ticket at(String id, long submittedAfterT0) {
        return Ticket.waiting(Fixtures.submission(id, 0, 1, submittedAfterT0, 3600));
    }

    @Test
    void sealedAndIngestedTickets_areListed_withTheLiveOnes_oldestFirst() {
        var sealed = at("sealed000000", 20).cancelledByRole(Fixtures.at(25)).unwrap();
        var ingested = running("ingested0000", "h1", 1).uploaded(host("h1"), 1, "hash", Fixtures.sealedPassed(), Fixtures.at(9)).unwrap().ticket();
        var live = at("live00000000", 30);
        var old = at("old000000000", -5);

        var listed = TicketListing.since(List.of(live, sealed, ingested, old), Fixtures.at(0));

        assertThat(listed).extracting(Ticket::id)
                          .containsExactly(id("ingested0000"), id("sealed000000"), id("live00000000"));
    }

    @Test
    void aTicketSubmittedAtSince_isIncluded() {
        assertThat(TicketListing.since(List.of(at("t00000000001", 10)), Fixtures.at(10))).hasSize(1);
    }
}
