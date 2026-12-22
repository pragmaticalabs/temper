package org.pragmatica.temper.v2.controller;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.ControllerError.NotLeaseHolder;
import org.pragmatica.temper.v2.controller.ControllerError.TicketAlreadySealed;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 3 "Only the lease holder writes the record" (IB4, S3.md), at the function level. Breaking input: an upload from a
/// revoked epoch. Only `(host, epoch)` of the `RUNNING` row stores; every other state or holder is `409 NotLeaseHolder`. A
/// controller that accepted an upload from any epoch would store the stale one. The Terra IT `RetiredEpochUpload409Test` is a
/// later lane's.
class RetiredEpochUpload409CoreTest {
    private final Ticket running = running("t00000000001", "h1", 2);

    @Test
    void theLeaseHolder_stores_andTheRowTurnsIngested() {
        var stored = running.uploaded(host("h1"), 2, "hash-a", Fixtures.sealedPassed(), at(9)).unwrap();

        assertThat(stored).isInstanceOf(Upload.Stored.class);
        assertThat(stored.ticket().state()).isEqualTo(Ingested.ingested("hash-a", at(9), Fixtures.sealedPassed()));
    }

    @Test
    void anUploadFromAnOlderEpoch_isNotTheLeaseHolder() {
        assertThat(failureOf(running.uploaded(host("h1"), 1, "hash-a", Fixtures.sealedPassed(), at(9)))).isInstanceOf(NotLeaseHolder.class);
    }

    @Test
    void anUploadFromAnotherHost_isNotTheLeaseHolder() {
        assertThat(failureOf(running.uploaded(host("h2"), 2, "hash-a", Fixtures.sealedPassed(), at(9)))).isInstanceOf(NotLeaseHolder.class);
    }

    @Test
    void anUploadAfterRetire_fromTheRetiredEpoch_isForASealedTicket() {
        var lost = running.retiredFrom(host("h1"), at(5));

        assertThat(failureOf(lost.uploaded(host("h1"), 2, "hash-a", Fixtures.sealedPassed(), at(9)))).as("#453: the ticket is sealed, which never heals").isInstanceOf(TicketAlreadySealed.class);
    }

    @Test
    void anUploadForAnUnstartedTicket_isNotTheLeaseHolder() {
        assertThat(failureOf(waiting("t00000000002", 0, 1).uploaded(host("h1"), 1, "hash-a", Fixtures.sealedPassed(), at(9)))).isInstanceOf(NotLeaseHolder.class);
        assertThat(failureOf(offered("t00000000003", "h1", 1, 1, 0).uploaded(host("h1"), 1, "hash-a", Fixtures.sealedPassed(), at(9)))).isInstanceOf(NotLeaseHolder.class);
    }
}
