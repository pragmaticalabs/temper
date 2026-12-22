package org.pragmatica.temper.v2.controller;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.ControllerError.RecordConflict;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 3 (IB4, S3.md). Breaking input: a second, different hash for a stored record. It is a `409 RecordConflict` and the
/// row keeps the first hash; the same hash again is a `200` repeat with nothing changed, even from a later epoch's retry. The
/// Terra IT `RecordConflictKeepsFirstTest` is a later lane's.
class RecordConflictKeepsFirstCoreTest {
    private final Ticket stored = running("t00000000001", "h1", 1).uploaded(host("h1"), 1, "first", Fixtures.sealedPassed(), at(9)).unwrap().ticket();

    @Test
    void aDifferentHash_isAConflict_andTheFirstStays() {
        assertThat(failureOf(stored.uploaded(host("h1"), 1, "second", Fixtures.sealedPassed(), at(10)))).isInstanceOf(RecordConflict.class);
        assertThat(stored.state()).isEqualTo(Ingested.ingested("first", at(9), Fixtures.sealedPassed()));
    }

    @Test
    void aDifferentHash_fromAnotherEpoch_isAConflictToo() {
        assertThat(failureOf(stored.uploaded(host("h1"), 2, "second", Fixtures.sealedPassed(), at(10)))).isInstanceOf(RecordConflict.class);
    }

    @Test
    void theSameHash_isARepeat_changingNothing() {
        var again = stored.uploaded(host("h1"), 1, "first", Fixtures.sealedPassed(), at(10)).unwrap();

        assertThat(again).isInstanceOf(Upload.Repeat.class);
        assertThat(again.ticket()).isEqualTo(stored);
    }
}
