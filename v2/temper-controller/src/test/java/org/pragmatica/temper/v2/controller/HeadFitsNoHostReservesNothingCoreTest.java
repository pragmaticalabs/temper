package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 8 "A head that fits no host reserves nothing" (F14, S3.md). Breaking input: `--mem` above every `H_nominal`, and all
/// hosts drained after submit. Such a head reserves no host, so the ticket behind it is offered; a head that fits some host's
/// `H_nominal` but not its `free` does reserve it and holds the tickets behind it back. The Terra IT
/// `HeadFitsNoHostReservesNothingTest` is a later lane's.
class HeadFitsNoHostReservesNothingCoreTest {
    private final Host polling = active("h1", 8, 1, 0, 8, 2);
    private final Fleet fleet = Fleet.fleet(List.of(polling));

    @Test
    void aHeadAboveEveryHNominal_reservesNothing_andTheNextTicketIsOffered() {
        var admission = Admission.offers(List.of(waiting("head00000000", 5, 10), waiting("small0000000", 0, 2)), fleet, polling.name(), clock(0, 10));

        assertThat(admission.reservation()).isEqualTo(Option.none());
        assertThat(admission.offers()).hasSize(1);
        assertThat(admission.offers().getFirst().id()).isEqualTo(id("small0000000"));
    }

    @Test
    void aHeadWithinHNominalButAboveFree_reservesTheHost_andHoldsTheNextBack() {
        var admission = Admission.offers(List.of(waiting("head00000000", 5, 6), waiting("small0000000", 0, 1)), fleet, polling.name(), clock(0, 10));

        assertThat(admission.reservation()).isEqualTo(Option.some(Admission.Reservation.reservation(id("head00000000"), host("h1"))));
        assertThat(admission.offers()).isEmpty();
    }

    @Test
    void afterAllHostsAreDrained_theHeadReservesNothing() {
        var draining = inState(polling, HostState.DRAINING);
        var admission = Admission.offers(List.of(waiting("head00000000", 5, 6), waiting("small0000000", 0, 1)),
                                         Fleet.fleet(List.of(draining)),
                                         polling.name(),
                                         clock(0, 10));

        assertThat(admission.reservation()).isEqualTo(Option.none());
        assertThat(admission.offers()).isEmpty();
    }
}
