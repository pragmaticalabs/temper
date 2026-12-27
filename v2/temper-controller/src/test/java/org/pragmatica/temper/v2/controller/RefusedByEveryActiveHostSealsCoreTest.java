package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Refused;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// #352, C-352b: a refusal only the agent's VERSION explains (`net-isolated-unsupported`, `run-deadline-over-max`) seals the ticket `REFUSED(<reason>)` once every ACTIVE host
/// has refused it at the version it runs NOW (a DRAINING host is never offered the ticket and does not block the seal, C-352d); until then the ticket waits and is offered to a host that has not refused. The failure input is `--net isolated` on a fleet where
/// no host supports it: one offer to each host, no 24 h wait. `no-run-deadline` still seals at the first refusal.
class RefusedByEveryActiveHostSealsCoreTest {
    private static final String TICKET = "t00000000001";
    private static final String NET = "net-isolated-unsupported";

    private final Host h1 = running(active("h1", 10, 1, 0), "v1");
    private final Host h2 = running(active("h2", 10, 1, 0), "v1");
    private final Host h3 = running(active("h3", 10, 1, 0), "v1");
    private final Fleet fleet = Fleet.fleet(List.of(h1, h2, h3));

    /// One poll of `polling` at agent `version`, listing a refusal of the ticket for `reason` when it is given; the ticket after the round, and the round.
    private record Step(Ticket ticket, Answered round) {
        boolean offeredTo() {
            return !round.admission().offers().isEmpty();
        }
    }

    private Step step(Fleet in, Host polling, String version, Ticket row, String reason) {
        var refused = reason == null
                      ? List.<Refused> of()
                      : List.of(Refused.refused(id(TICKET), reason));
        var body = Fixtures.poll(version, 1, 10, 10, List.of(), List.of(), refused, List.of());
        var round = (Answered) PollRound.round(polling, body, List.of(row), in, clock(0, 5));

        return new Step(round.changed().stream().findFirst().orElse(row), round);
    }

    private static Ticket offeredTo(String host) {
        return Fixtures.offered(TICKET, host, 1, 1, 0);
    }

    @Test
    void netIsolatedOnAFleetWhereNoHostSupportsIt_sealsAfterOneOfferToEachHost() {
        var afterH1 = step(fleet, h1, "v1", offeredTo("h1"), NET);
        var afterH2 = step(fleet, h2, "v1", reofferedTo(afterH1.ticket(), "h2"), NET);
        var afterH3 = step(fleet, h3, "v1", reofferedTo(afterH2.ticket(), "h3"), NET);

        assertThat(afterH1.ticket().state()).as("one host refused").isInstanceOf(Waiting.class);
        assertThat(afterH2.ticket().state()).as("two of three refused").isInstanceOf(Waiting.class);
        assertThat(afterH3.ticket().state()).as("the third refusal").isInstanceOf(Sealed.class);
        assertThat(((Sealed) afterH3.ticket().state()).verdict()).isEqualTo(Verdict.Refused.refusedWith(RefusalReason.NET_ISOLATED_UNSUPPORTED,
                                                                                                         "net-isolated-unsupported@h1/v1; net-isolated-unsupported@h2/v1; net-isolated-unsupported@h3/v1"));
        assertThat(afterH3.offeredTo()).as("a sealed ticket is offered to nobody").isFalse();
    }

    @Test
    void twoOfThreeRefused_staysWaiting_andIsOfferedToTheThird_notToARefusingHost() {
        var afterH1 = step(fleet, h1, "v1", offeredTo("h1"), NET);
        var afterH2 = step(fleet, h2, "v1", reofferedTo(afterH1.ticket(), "h2"), NET);

        assertThat(afterH1.offeredTo()).as("the host that just refused is not offered it again").isFalse();
        assertThat(afterH2.offeredTo()).as("the second refusing host is not offered it again").isFalse();
        assertThat(step(fleet, h1, "v1", afterH2.ticket(), null).offeredTo()).as("h1 polls again").isFalse();
        assertThat(step(fleet, h3, "v1", afterH2.ticket(), null).ticket().state()).as("h3 polls: offered").isInstanceOf(Offered.class);
    }

    @Test
    void aHostWhoseVersionChangedAfterItsRefusal_isOfferedTheTicketAgain_andItsOldRefusalNoLongerCounts() {
        var afterH1 = step(fleet, h1, "v1", offeredTo("h1"), NET);
        var afterH2 = step(fleet, h2, "v1", reofferedTo(afterH1.ticket(), "h2"), NET);
        var upgraded = Fleet.fleet(List.of(running(h1, "v2"), h2, h3));
        var h1AtV2 = step(upgraded, running(h1, "v2"), "v2", afterH2.ticket(), null);

        assertThat(h1AtV2.ticket().state()).as("h1 at v2 is offered the ticket again").isInstanceOf(Offered.class);
        assertThat(h1AtV2.offeredTo()).isTrue();
        var h3Refuses = step(upgraded, h3, "v1", reofferedTo(afterH2.ticket(), "h3"), NET);
        assertThat(h3Refuses.ticket().state()).as("h3's refusal does not complete the set: h1's counted refusal is of v1, it runs v2").isInstanceOf(Waiting.class);
    }

    @Test
    void anActiveHostRefusesWhileAnotherIsDraining_sealsAtOnce_theCauseNamesOnlyTheActiveHost() {
        var drainingFleet = Fleet.fleet(List.of(h1, inState(h2, HostState.DRAINING), inState(h3, HostState.RETIRED)));
        var sealed = step(drainingFleet, h1, "v1", offeredTo("h1"), NET).ticket();

        assertThat(sealed.state()).as("a DRAINING host is never offered the ticket, so it cannot refuse; waiting for it is the #352 defect").isInstanceOf(Sealed.class);
        assertThat(((Sealed) sealed.state()).verdict()).isEqualTo(Verdict.Refused.refusedWith(RefusalReason.NET_ISOLATED_UNSUPPORTED, "net-isolated-unsupported@h1/v1"));
    }

    @Test
    void aDrainingHostThatRefusedBeforeItDrained_isNotNamedInTheCause() {
        var afterH2 = step(fleet, h2, "v1", offeredTo("h2"), NET);
        var drained = Fleet.fleet(List.of(h1, inState(h2, HostState.DRAINING), inState(h3, HostState.RETIRED)));
        var sealed = step(drained, h1, "v1", reofferedTo(afterH2.ticket(), "h1"), NET).ticket();

        assertThat(((Sealed) sealed.state()).verdict()).isEqualTo(Verdict.Refused.refusedWith(RefusalReason.NET_ISOLATED_UNSUPPORTED, "net-isolated-unsupported@h1/v1"));
    }

    @Test
    void aHostThatRetiredBeforeTheSeal_isLeftOutOfTheCause() {
        var afterH3 = step(fleet, h3, "v1", offeredTo("h3"), NET);
        var afterH1 = step(fleet, h1, "v1", reofferedTo(afterH3.ticket(), "h1"), NET);
        var retired = Fleet.fleet(List.of(h1, h2, inState(h3, HostState.RETIRED)));
        var sealed = step(retired, h2, "v1", reofferedTo(afterH1.ticket(), "h2"), NET).ticket();

        assertThat(((Sealed) sealed.state()).verdict()).isEqualTo(Verdict.Refused.refusedWith(RefusalReason.NET_ISOLATED_UNSUPPORTED,
                                                                                               "net-isolated-unsupported@h1/v1; net-isolated-unsupported@h2/v1"));
    }

    @Test
    void aHostThatUpgradedBeforeTheSeal_isLeftOutOfTheCause_itsRefusalOfTheOldVersionNoLongerStands() {
        var afterH3 = step(fleet, h3, "v1", offeredTo("h3"), NET);
        var afterH1 = step(fleet, h1, "v1", reofferedTo(afterH3.ticket(), "h1"), NET);
        var upgradedAndDrained = Fleet.fleet(List.of(h1, h2, inState(running(h3, "v2"), HostState.DRAINING)));
        var sealed = step(upgradedAndDrained, h2, "v1", reofferedTo(afterH1.ticket(), "h2"), NET).ticket();

        assertThat(((Sealed) sealed.state()).verdict()).isEqualTo(Verdict.Refused.refusedWith(RefusalReason.NET_ISOLATED_UNSUPPORTED,
                                                                                               "net-isolated-unsupported@h1/v1; net-isolated-unsupported@h2/v1"));
    }

    @Test
    void noEligibleHost_neverSeals() {
        var refused = step(fleet, h1, "v1", offeredTo("h1"), NET).ticket();
        var none = Fleet.fleet(List.of(inState(h1, HostState.RETIRED), inState(h2, HostState.NEW)));

        assertThat(refused.sealedWhenRefusedByAll(none, at(5)).state()).isInstanceOf(Waiting.class);
    }

    @Test
    void aFleetOfOnlyDrainingHosts_keepsARefusedTicketWaiting_andTheOfferRefusedAlarmFires() {
        var refused = step(fleet, h1, "v1", offeredTo("h1"), NET).ticket();
        var drainingOnly = Fleet.fleet(List.of(inState(h1, HostState.DRAINING)));
        var alarms = Alarms.list(List.of(refused), drainingOnly, Option.none(), List.of(), clock(0, 10)).stream().map(Alarm::text).toList();

        assertThat(refused.sealedWhenRefusedByAll(drainingOnly, at(5)).state()).as("no ACTIVE host can be asked, so nothing is sealed over an empty set").isInstanceOf(Waiting.class);
        assertThat(alarms).as("the operator is told the ticket is refused and waiting").anyMatch(text -> text.contains("offer-refused") && text.contains(TICKET));
    }

    @Test
    void aTicketPinnedToOneHost_sealsWhenThatHostRefuses() {
        var pinned = Ticket.ticket(submission(TICKET, spec(1, false), 0, 1, 0, 3600, Option.some(host("h1"))),
                                   1,
                                   Offered.offered(host("h1"), 1, 1, at(0)));

        assertThat(step(fleet, h1, "v1", pinned, NET).ticket().state()).isInstanceOf(Sealed.class);
    }

    @Test
    void aDrainOfTheLastNonRefusingHost_sealsOverTheActiveHostsThatRefused() {
        var afterH1 = step(fleet, h1, "v1", offeredTo("h1"), NET);
        var afterH2 = step(fleet, h2, "v1", reofferedTo(afterH1.ticket(), "h2"), NET);
        var h3Drained = Fleet.fleet(List.of(h1, h2, inState(h3, HostState.DRAINING)));

        assertThat(step(h3Drained, h1, "v1", afterH2.ticket(), null).ticket().state()).isInstanceOf(Sealed.class);
    }

    @Test
    void noRunDeadline_stillSealsAtTheFirstRefusal() {
        assertThat(step(fleet, h1, "v1", offeredTo("h1"), "no-run-deadline").ticket().state()).isInstanceOf(Sealed.class);
    }

    @Test
    void aRefusalThatReadsTheHost_neverCountsTowardTheSeal() {
        var first = step(fleet, h1, "v1", offeredTo("h1"), "disk-low");

        assertThat(first.ticket().refusals()).isEmpty();
        assertThat(first.offeredTo()).as("a transient refusal is offered again at once").isTrue();
    }

    @Test
    void runDeadlineOverMaxAlone_sealsAfterOneOfferToEachActiveHost() {
        var over = RefusalReason.RUN_DEADLINE_OVER_MAX.text();
        var afterH1 = step(fleet, h1, "v1", offeredTo("h1"), over);
        var afterH2 = step(fleet, h2, "v1", reofferedTo(afterH1.ticket(), "h2"), over);
        var afterH3 = step(fleet, h3, "v1", reofferedTo(afterH2.ticket(), "h3"), over);

        assertThat(afterH1.ticket().state()).as("one host refused").isInstanceOf(Waiting.class);
        assertThat(afterH2.ticket().state()).as("two of three refused").isInstanceOf(Waiting.class);
        assertThat(afterH3.ticket().state()).as("the third refusal").isInstanceOf(Sealed.class);
        assertThat(((Sealed) afterH3.ticket().state()).verdict()).isEqualTo(Verdict.Refused.refusedWith(RefusalReason.RUN_DEADLINE_OVER_MAX,
                                                                                                         "run-deadline-over-max@h1/v1; run-deadline-over-max@h2/v1; run-deadline-over-max@h3/v1"));
        assertThat(afterH3.offeredTo()).as("a sealed ticket is offered to nobody").isFalse();
    }

    /// A closed host is offered the ticket that names it, so it can refuse it, and there is no other host to wait for.
    @Test
    void aDrainingHostThatRefusesTheTicketPinnedToIt_seals() {
        var closed = inState(h1, HostState.DRAINING);
        var pinned = Ticket.waiting(submission(TICKET, spec(1, false), 0, 1, 0, 3600, Option.some(host("h1"))));

        assertThat(step(Fleet.fleet(List.of(closed, h2)), closed, "v1", reofferedTo(pinned, "h1"), NET).ticket().state()).isInstanceOf(Sealed.class);
    }

    private static Ticket reofferedTo(Ticket waiting, String host) {
        return waiting.offeredTo(host(host), 1, at(1));
    }
}
