package org.pragmatica.temper.v2.controller;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.ControllerError.BudgetExceedsFleet;
import org.pragmatica.temper.v2.controller.ControllerError.HostCannotRunKind;
import org.pragmatica.temper.v2.controller.ControllerError.NoHostRunsKind;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// #550: a `script` ticket is never offered to an agent that has not reported the kind, since an agent built before the kind fails its whole poll on the offer. The breaking
/// input is an ACTIVE host whose poll names no kinds and one WAITING script ticket. Such a host is not reserved for it either, a submit no host can run is refused by
/// name, and the kinds every agent has always run are offered to it as before.
class KindReportedBeforeOfferCoreTest {
    private static final Option<List<String>> ALL = Option.some(List.of("build", "mutate", "exec", "script"));

    private static Spec spec(String kind) {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper",
                                          SHA,
                                          kind,
                                          kind.equals("script") ? List.of("ops/check.sh", "-x") : List.of("verify"),
                                          List.of(),
                                          List.of(),
                                          Option.some(1),
                                          1,
                                          false,
                                          kind.equals("mutate") ? List.of("m1") : List.of(),
                                          false,
                                          "host",
                                          Option.some(600)),
                          64 * GIB)
                   .unwrap();
    }

    private static Submission of(String kind, String id, long budget, Option<HostName> pin) {
        return submission(id, spec(kind), 5, budget, 0, 3600, pin);
    }

    private static Ticket script(long budget) {
        return Ticket.waiting(of("script", "script000000", budget, Option.none()));
    }

    private static Host naming(Host host, Option<List<String>> kinds) {
        return Host.host(host.name(), host.state(), host.hNominal(), host.epoch(), host.lastPoll(), host.tunnel(), host.report().map(last -> last.withKinds(kinds)));
    }

    private static Admission offers(List<Ticket> waiting, Host polling, Host... others) {
        var hosts = new ArrayList<>(List.of(others));

        hosts.add(polling);
        return Admission.offers(waiting, Fleet.fleet(hosts), polling.name(), clock(0, 10));
    }

    @Test
    void aHostWhosePollNamesNoKinds_isNotOfferedAScript() {
        assertThat(offers(List.of(script(1)), active("h1", 10, 1, 0)).offers()).isEmpty();
    }

    @Test
    void aHostThatNamesOtherKinds_isNotOfferedAScript() {
        assertThat(offers(List.of(script(1)), naming(active("h1", 10, 1, 0), Option.some(List.of("build", "of-a-later-agent")))).offers()).isEmpty();
    }

    @Test
    void aHostThatNamesTheKind_isOfferedIt() {
        var offers = offers(List.of(script(1)), naming(active("h1", 10, 1, 0), ALL)).offers();

        assertThat(offers).hasSize(1);
        assertThat(offers.getFirst().spec().kind()).isEqualTo(JobKind.SCRIPT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"build", "mutate", "exec"})
    void aHostWhosePollNamesNoKinds_isOfferedEveryKindItAlwaysRan(String kind) {
        var ticket = Ticket.waiting(of(kind, "other0000000", 1, Option.none()));

        assertThat(offers(List.of(ticket), active("h1", 10, 1, 0)).offers()).hasSize(1);
    }

    /// The script fits the full host by `H_nominal` but not by what is free, which is what reserves a host; the ticket behind it must still be offered there.
    @Test
    void aHostThatCannotRunTheKind_isNotReservedForIt() {
        var behind = Ticket.waiting(submission("small0000000", 0, 1, 1, 3600));
        var old = offers(List.of(script(6), behind), active("h1", 8, 1, 0, 8, 2));
        var current = offers(List.of(script(6), behind), naming(active("h1", 8, 1, 0, 8, 2), ALL));

        assertThat(old.reservation()).isEqualTo(Option.none());
        assertThat(old.offers()).extracting(offer -> offer.id()).containsExactly(id("small0000000"));
        assertThat(current.reservation()).as("control: a host that runs it is reserved").isEqualTo(Option.some(Admission.Reservation.reservation(id("script000000"), host("h1"))));
    }

    /// An idle host that cannot run the script is no other place for it: the polling host is the one to reserve.
    @Test
    void anIdleHostThatCannotRunTheKind_isNoOtherPlaceForIt() {
        var admission = offers(List.of(script(6)), naming(active("h1", 8, 1, 0, 8, 2), ALL), active("h2", 8, 1, 0));

        assertThat(admission.reservation()).isEqualTo(Option.some(Admission.Reservation.reservation(id("script000000"), host("h1"))));
    }

    /// #538's soft avoid: the host the first run was on is skipped only while another could take the ticket, and a host that cannot run the kind could not.
    @Test
    void aRebookedScript_isOfferedAgainWhereItRan_whenNoOtherHostRunsTheKind() {
        var first = of("script", "script000000", 1, Option.none());
        var rebooked = Ticket.waiting(Submission.submission(first.id(), first.spec(), first.priority(), first.submittedAt(), first.deadline(), first.budget(), first.pin(),
                                                            first.source(), first.dedupKey(), Option.some(RebookLink.rebookLink(id("origin000000"), Option.some(host("h1")), false, false))));

        assertThat(offers(List.of(rebooked), naming(active("h1", 10, 1, 0), ALL), active("h2", 10, 1, 0)).offers()).hasSize(1);
        assertThat(offers(List.of(rebooked), naming(active("h1", 10, 1, 0), ALL), naming(active("h2", 10, 1, 0), ALL)).offers()).as("control").isEmpty();
    }

    @Test
    void aPollCarriesItsKindsIntoTheReport_theKnownOnesOnce_andTheNextPollReplacesThem() {
        var host = active("h1", 10, 1, 0);
        var statement = Statement.statement(List.of(), List.of(), List.of(), List.of(), List.of());
        var named = host.reported(emptyPoll(1, 10, 10).withKinds(List.of(JobKind.values())), statement, at(5));
        var silent = named.reported(emptyPoll(1, 10, 10), statement, at(10));

        assertThat(named.runs(JobKind.SCRIPT)).isTrue();
        assertThat(silent.runs(JobKind.SCRIPT)).as("an agent rolled back names none").isFalse();
        assertThat(silent.runs(JobKind.BUILD)).isTrue();
        assertThat(report(10, 10).withKinds(Option.some(List.of("script", "script", "unknown"))).kinds()).isEqualTo(Option.some(List.of("script")));
        assertThat(running(named.reserved(at(6)).unreserved(at(7)), "v2").runs(JobKind.SCRIPT)).as("every copy of the report keeps them").isTrue();
    }

    @Test
    void aSubmitNoActiveHostCanRun_isRefusedByName() {
        var draining = inState(naming(active("h2", 10, 1, 0), ALL), HostState.DRAINING);
        var old = Fleet.fleet(List.of(active("h1", 10, 1, 0), draining));
        var able = Fleet.fleet(List.of(active("h1", 10, 1, 0), naming(active("h2", 10, 1, 0), ALL)));

        assertThat(failureOf(Admission.admissible(of("script", "script000000", 1, Option.none()), old))).isInstanceOf(NoHostRunsKind.class);
        assertThat(Admission.admissible(of("script", "script000000", 1, Option.none()), able).isSuccess()).isTrue();
        assertThat(Admission.admissible(of("build", "build0000000", 1, Option.none()), old).isSuccess()).as("a build needs no report").isTrue();
    }

    @Test
    void aSubmitPinnedToAHostThatCannotRunIt_isRefusedByName_thoughAnotherCan() {
        var fleet = Fleet.fleet(List.of(active("h1", 10, 1, 0), naming(active("h2", 10, 1, 0), ALL)));

        assertThat(failureOf(Admission.admissible(of("script", "script000000", 1, Option.some(host("h1"))), fleet))).isInstanceOf(HostCannotRunKind.class);
        assertThat(Admission.admissible(of("script", "script000000", 1, Option.some(host("h2"))), fleet).isSuccess()).isTrue();
    }

    /// The budget is asked of the hosts that run the kind: a big host that cannot run it is no room for it.
    @Test
    void aBudgetOnlyAnIncapableHostHolds_exceedsTheFleet() {
        var fleet = Fleet.fleet(List.of(active("h1", 100, 1, 0), naming(active("h2", 10, 1, 0), ALL)));

        assertThat(failureOf(Admission.admissible(of("script", "script000000", 50, Option.none()), fleet))).isInstanceOf(BudgetExceedsFleet.class);
        assertThat(Admission.admissible(of("build", "build0000000", 50, Option.none()), fleet).isSuccess()).isTrue();
    }

    /// The alarm's question for a ticket already WAITING: the kind narrows the fleet for a script only, every other kind is counted as before.
    @Test
    void aWaitingScriptThatFitsOnlyAHostThatHasNotReportedTheKind_exceedsTheFleet_aBuildOfTheSameSizeDoesNot() {
        var fleet = Fleet.fleet(List.of(active("h1", 100, 1, 0), naming(active("h2", 10, 1, 0), ALL)));

        assertThat(Admission.exceedsFleet(script(50), fleet)).isTrue();
        assertThat(Admission.exceedsFleet(Ticket.waiting(of("build", "build0000000", 50, Option.none())), fleet)).isFalse();
        assertThat(Admission.exceedsFleet(script(10), fleet)).as("control: it fits the host that runs it").isFalse();
    }

    private static List<String> alarms(Ticket ticket, Host... hosts) {
        return Alarms.list(List.of(ticket), Fleet.fleet(List.of(hosts)), Option.none(), List.of(), clock(0, 10)).stream().map(Alarm::text).toList();
    }

    /// The memory is not what the ticket lacks, so the alarm must not send the operator to look for a bigger host.
    @Test
    void aWaitingScriptNoActiveHostRuns_isAlarmedByThatName_notByItsBudget() {
        var able = naming(active("h2", 10, 1, 0), ALL);

        assertThat(alarms(script(1), active("h1", 10, 1, 0))).containsExactly("no-host-runs-kind(script000000: script)");
        assertThat(alarms(script(1), active("h1", 10, 1, 0), inState(able, HostState.DRAINING))).containsExactly("no-host-runs-kind(script000000: script)");
        assertThat(alarms(Ticket.waiting(of("script", "script000000", 1, Option.some(host("h1")))), active("h1", 10, 1, 0), able)).as("pinned").containsExactly("no-host-runs-kind(script000000: script)");
        assertThat(alarms(script(50), able)).as("control: a host runs it and is too small").containsExactly("budget-exceeds-fleet(script000000)");
        assertThat(alarms(Ticket.waiting(of("build", "build0000000", 50, Option.none())), active("h1", 10, 1, 0))).as("control: a build").containsExactly("budget-exceeds-fleet(build0000000)");
    }

    @Test
    void aHostThatDoesNotRunTheKind_hasNotRefusedTheTicket() {
        var ticket = script(1);
        var fleet = Fleet.fleet(List.of(active("h1", 10, 1, 0)));

        assertThat(ticket.runnableOn(active("h1", 10, 1, 0))).isFalse();
        assertThat(ticket.sealedWhenRefusedByAll(fleet, at(1))).as("nothing refused it, so nothing seals it").isEqualTo(ticket);
    }

    /// Agents are updated one by one: the one host that runs the kind refused it, and the host that does not is never asked, so waiting for its answer would hold the ticket to its deadline.
    @Test
    void theOnlyHostThatRunsTheKind_refusedTheTicket_soItSeals_thoughAnotherHostIsActive() {
        var able = naming(running(active("h2", 10, 1, 0), "v1"), ALL);
        var refused = script(1).offeredTo(able.name(), 1, at(1)).refusedBy(able.name(), 1, "net-isolated-unsupported", "v1", at(2));
        var alsoAble = naming(active("h1", 10, 1, 0), ALL);

        assertThat(refused.refusedAt(able)).as("the refusal stands").isTrue();
        assertThat(refused.sealedWhenRefusedByAll(Fleet.fleet(List.of(active("h1", 10, 1, 0), able)), at(3)).state()).isInstanceOf(TicketState.Sealed.class);
        assertThat(refused.sealedWhenRefusedByAll(Fleet.fleet(List.of(alsoAble, able)), at(3))).as("control: another host that runs it was not asked yet").isEqualTo(refused);
    }

    /// The host is closed on purpose and the ticket starts when it opens; only what that host lacks is worth an alarm.
    @Test
    void aTicketPinnedToADrainingHost_isAlarmedOnlyForWhatThatHostCannotDo() {
        var able = inState(naming(active("h2", 10, 1, 0), ALL), HostState.DRAINING);
        var unable = inState(active("h2", 10, 1, 0), HostState.DRAINING);
        var other = naming(active("h1", 100, 1, 0), ALL);

        assertThat(alarms(pinnedScript(1), other, able)).isEmpty();
        assertThat(alarms(pinnedScript(1), other, unable)).containsExactly("no-host-runs-kind(script000000: script)");
        assertThat(alarms(pinnedScript(50), other, able)).containsExactly("budget-exceeds-fleet(script000000)");
        assertThat(alarms(pinnedScript(1), other, inState(able, HostState.RETIRED))).as("it never opens again").containsExactly("no-host-runs-kind(script000000: script)");
    }

    private static Ticket pinnedScript(long budget) {
        return Ticket.waiting(of("script", "script000000", budget, Option.some(host("h2"))));
    }
}
