package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// #538 (C-T538): a re-book prefers a host other than the one it ran on (soft), and after a full disk never returns to it (hard).
class RebookPlacementCoreTest {
    private static Ticket rebook(boolean hard) {
        var original = submission("rebook000001", 0, 2, 0, 3600);
        var link = RebookLink.rebookLink(id("original0001"), Option.some(host("h1")), hard, false);

        return Ticket.waiting(Submission.submission(original.id(), original.spec(), 0, original.submittedAt(), original.deadline(), 2, Option.none(), original.source(), Option.none(), Option.some(link)));
    }

    private Admission offersTo(Ticket ticket, Host polling, Host other) {
        return Admission.offers(List.of(ticket), Fleet.fleet(List.of(polling, other)), polling.name(), clock(0, 10));
    }

    @Test
    void theHostItRanOn_isSkipped_whileAnotherCouldTakeIt() {
        assertThat(offersTo(rebook(false), active("h1", 10, 1, 0), active("h2", 10, 1, 0)).offers()).isEmpty();
    }

    @Test
    void aHostThatIsNotTheOneItRanOn_isOffered() {
        assertThat(offersTo(rebook(false), active("h2", 10, 1, 0), active("h1", 10, 1, 0)).offers()).hasSize(1);
    }

    @Test
    void theHostItRanOn_isOffered_whenItIsTheOnlyOne() {
        var polling = active("h1", 10, 1, 0);

        assertThat(Admission.offers(List.of(rebook(false)), Fleet.fleet(List.of(polling)), polling.name(), clock(0, 10)).offers()).hasSize(1);
    }

    @Test
    void afterAFullDisk_theHostIsNeverOffered_evenWhenItIsTheOnlyOne() {
        var polling = active("h1", 10, 1, 0);

        assertThat(Admission.offers(List.of(rebook(true)), Fleet.fleet(List.of(polling)), polling.name(), clock(0, 10)).offers()).isEmpty();
        assertThat(Admission.exceedsFleet(rebook(true), Fleet.fleet(List.of(polling)))).isTrue();
    }
}
