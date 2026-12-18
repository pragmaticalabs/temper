package org.pragmatica.temper.v2.controller;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.protocol.verdict.SealBound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// C-AD4-1 (temper#473), EASY backfill on the reserved host. Breaking input: the 07:55Z cloudbb-15 state, a head of 16G reserved there,
/// 13.9 GiB free, an 8G job running since 06:24:32Z with run deadline 10800 s (so the shadow is 09:24:32Z). Units are tenths of a GiB.
/// A ticket behind the head is offered when it ends (accept + preparation + run deadline + the 60 s margin) by the shadow, or leaves the head its room; never past either.
class BackfillOnReservedHostCoreTest {
    private static final long NOW = 10;
    private static final long SINCE = NOW - 5428;
    private static final long OFFER = Ticket.OFFER_LIFETIME.toSeconds();
    private static final long PREPARE = SealBound.PREPARE.toSeconds();
    /// Every end is accept + PREPARE + run deadline + MARGIN (C-AD4-1 amendment 3); a candidate's accept is now + OFFER_LIFETIME.
    private static final long SHADOW = SINCE + PREPARE + 10800 + 60;
    private static final long LATEST_THAT_ENDS_BY_SHADOW = SHADOW - NOW - OFFER - PREPARE - 60;

    private final Host c15 = active("c15", 220, 1, 0, 220, 139);
    private final Fleet fleet = Fleet.fleet(List.of(c15, active("c14", 220, 1, 0, 220, 20)));

    private static Ticket queued(String id, int priority, long budget, long submittedAfterT0, Option<Integer> runDeadline, boolean exclusive) {
        return Ticket.waiting(Fixtures.submission(id, spec(1, exclusive, runDeadline), priority, budget, submittedAfterT0, 86400, Option.none()));
    }

    private static Ticket head(boolean exclusive) {
        return queued("head00000000", 5, 160, 0, Option.some(3600), exclusive);
    }

    private static Ticket tail(String id, long budget, int runDeadline) {
        return queued(id, 0, budget, 1, Option.some(runDeadline), false);
    }

    private static Ticket jobSince(Option<Long> since) {
        return Ticket.ticket(Fixtures.submission("job000000000", spec(1, false, Option.some(10800)), 0, 80, 0, 86400, Option.none()),
                             1,
                             Running.running(host("c15"), 1, false, since.map(Fixtures::at)));
    }

    private Admission offers(Ticket head, Ticket candidate, Option<Long> since) {
        return Admission.offers(new ArrayList<>(List.of(head, candidate, jobSince(since))), fleet, c15.name(), clock(0, NOW));
    }

    private Admission offers(Ticket candidate) {
        return offers(head(false), candidate, Option.some(SINCE));
    }

    @Test
    void the0755ZState_anEightGigTicketThatEndsBeforeTheShadowIsOffered_andOneThatOutlivesItIsNot() {
        var short_ = offers(tail("short0000000", 80, 3600));
        var long_ = offers(tail("long00000000", 80, 14400));

        assertThat(short_.reservation()).isEqualTo(Option.some(Admission.Reservation.reservation(id("head00000000"), host("c15"))));
        assertThat(short_.offers()).extracting(offer -> offer.id().text()).containsExactly("short0000000");
        assertThat(long_.reservation()).isEqualTo(short_.reservation());
        assertThat(long_.offers()).isEmpty();
    }

    @Test
    void aTicketWhosePreparationMayTakeTenMinutes_isNotOfferedWhenOnlyItsRunDeadlineEndsByTheShadow() {
        var withoutPreparation = (int) (SHADOW - NOW - 60);

        assertThat(offers(tail("slow00000000", 80, withoutPreparation - 45)).offers()).isEmpty();
        assertThat(offers(tail("slow00000001", 80, (int) LATEST_THAT_ENDS_BY_SHADOW + 1)).offers()).isEmpty();
    }

    @Test
    void aRowAndACandidateWithTheSameAcceptAndDeadline_getTheSameEnd() {
        var accept = NOW + OFFER;
        var row = Ticket.ticket(Fixtures.submission("row000000000", spec(1, false, Option.some(3600)), 0, 40, 0, 86400, Option.none()),
                                1,
                                Running.running(host("c15"), 1, false, Option.some(at(accept))));
        var candidate = tail("cand00000000", 40, 3600);
        var field = Admission.Field.field(fleet, c15.name(), List.of(row, candidate), clock(0, NOW));

        assertThat(field.end(row)).isEqualTo(field.end(candidate));
        assertThat(field.end(row).map(end -> end.getEpochSecond() - T0.value().getEpochSecond())).isEqualTo(Option.some(accept + PREPARE + 3600 + 60));
    }

    @Test
    void theMarginBoundary_exactlyShadowLessSixtySecondsIsOffered_oneSecondPastIsNot() {
        assertThat(offers(tail("edge00000000", 80, (int) LATEST_THAT_ENDS_BY_SHADOW)).offers()).hasSize(1);
        assertThat(offers(tail("past00000000", 80, (int) LATEST_THAT_ENDS_BY_SHADOW + 1)).offers()).isEmpty();
    }

    @Test
    void aRowWithNoSince_countsAsStartedNow() {
        var shadowAtNow = 10800 - (int) OFFER;

        assertThat(offers(head(false), tail("edge00000000", 80, shadowAtNow), Option.none()).offers()).hasSize(1);
        assertThat(offers(head(false), tail("past00000000", 80, shadowAtNow + 1), Option.none()).offers()).isEmpty();
    }

    @Test
    void aTicketThatOutlivesTheShadow_isOfferedWhenTheHeadStillFitsAroundIt() {
        assertThat(offers(tail("small0000000", 40, 14400)).offers()).hasSize(1);
        assertThat(offers(tail("large0000000", 80, 14400)).offers()).isEmpty();
    }

    @Test
    void anExclusiveHead_leavesNoRoom_soOnlyATicketThatEndsByTheShadowIsOffered() {
        assertThat(offers(head(true), tail("short0000000", 40, 3600), Option.some(SINCE)).offers()).hasSize(1);
        assertThat(offers(head(true), tail("long00000000", 40, 14400), Option.some(SINCE)).offers()).isEmpty();
    }

    @Test
    void anExclusiveTicket_isNotBackfilledOnABusyHost() {
        var exclusive = queued("excl00000000", 0, 10, 1, Option.some(3600), true);

        assertThat(offers(exclusive).offers()).isEmpty();
    }

    @Test
    void aCandidateWithoutARunDeadline_isNeverBackfilled() {
        assertThat(offers(queued("none00000000", 0, 40, 1, Option.none(), false)).offers()).isEmpty();
    }
}
