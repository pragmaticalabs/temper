package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// C-CG (CTO ruling 2026-12-10): liveness is not capacity. An agent that cannot read its headroom still polls (`h = 0`, `free = 0`, the local alarm
/// `headroom-unknown`); the host is known to the fleet, with a report, and offered nothing, not even an `--exclusive` ticket (which needs no
/// `free`). `H_nominal` is fixed by the first poll that knows the headroom, so a first poll that does not know it does not freeze it at 0: the
/// next poll that does sets it, once. Breaking inputs: the unknown poll first, then the known one; a known poll after the nominal is set.
class HeadroomUnknownHostHasNoCapacityCoreTest {
    private static final Host FRESH = Host.newHost(host("h1"), 0);

    private static PollBody unknown() {
        return withAlarms(emptyPoll(1, 0, 0), List.of(Alarms.HEADROOM_UNKNOWN, "headroom read failed: No such host file: x"));
    }

    private static PollBody withAlarms(PollBody poll, List<String> alarms) {
        return new PollBody(poll.epoch(), poll.agentVersion(), poll.termsSha256(), poll.h(), poll.free(), 0, poll.diskFree(), 0,
                            Partitions.partitions(0, 0, 0), List.of(), List.of(), List.of(), List.of(), List.of(), alarms);
    }

    private static Answered round(Host host, PollBody poll, List<Ticket> rows) {
        return (Answered) PollRound.round(host, poll, rows, Fleet.fleet(List.of(host)), clock(0, 10));
    }

    /// The host after that first poll, opened by an operator: a closed host is offered nothing anyway, and would hide the rule under test.
    private static Host opened(Answered first) {
        return first.host().undrained().unwrap();
    }

    private static Ticket exclusive() {
        return Ticket.waiting(Fixtures.submission("x00000000000", spec(1, true), 0, 1, 0, 3600, Option.none()));
    }

    @Test
    void anUnknownFirstPoll_listsTheHostWithAReport_andNoCapacity() {
        var answered = round(FRESH, unknown(), List.of());

        assertThat(answered.host().state()).isEqualTo(HostState.DRAINING);
        assertThat(answered.host().report().isPresent()).isTrue();
        assertThat(answered.host().headroomUnknown()).isTrue();
        assertThat(answered.host().hNominal()).as("nothing to freeze: unset").isZero();
    }

    @Test
    void anUnknownHost_isOfferedNothing_notEvenAnExclusiveTicket() {
        var answered = round(opened(round(FRESH, unknown(), List.of())), unknown(), List.of(waiting("w00000000001", 0, 1), exclusive()));

        assertThat(answered.admission().offers()).isEmpty();
        assertThat(answered.admission().reservation()).isEqualTo(Option.none());
    }

    @Test
    void anUnknownHost_isNotOfferable() {
        var answered = round(opened(round(FRESH, unknown(), List.of())), unknown(), List.of());

        assertThat(HostSilence.offerable(answered.host(), clock(0, 10))).isFalse();
    }

    @Test
    void aLaterPollThatKnowsTheHeadroom_setsHNominal_andTheHostIsOfferedAgain() {
        var first = round(FRESH, unknown(), List.of());
        var second = round(opened(first), emptyPoll(1, 8, 8), List.of(waiting("w00000000001", 0, 5)));

        assertThat(second.host().hNominal()).as("not frozen at the unknown poll's 0").isEqualTo(8);
        assertThat(second.host().headroomUnknown()).isFalse();
        assertThat(second.admission().offers()).hasSize(1);
    }

    @Test
    void aKnownFirstPoll_fixesHNominalAtOnce_andALaterPollNeverMovesIt() {
        var first = round(Host.newHost(host("h1"), 8), emptyPoll(1, 8, 8), List.of());
        var later = round(first.host(), emptyPoll(1, 6, 6), List.of());

        assertThat(first.host().hNominal()).isEqualTo(8);
        assertThat(later.host().hNominal()).isEqualTo(8);
    }

    @Test
    void anUnknownPollAfterTheNominalIsSet_keepsIt_butOffersNothing() {
        var first = round(Host.newHost(host("h1"), 8), emptyPoll(1, 8, 8), List.of());
        var later = round(opened(first), unknown(), List.of(waiting("w00000000001", 0, 1)));

        assertThat(later.host().hNominal()).isEqualTo(8);
        assertThat(later.admission().offers()).isEmpty();
    }
}
