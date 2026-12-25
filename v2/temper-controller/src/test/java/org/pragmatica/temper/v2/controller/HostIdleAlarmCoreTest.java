package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Accepted;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// `host-idle(<host>)`: an ACTIVE host that polls and has held no job for more than 10 minutes while a ticket it could take has waited as long.
/// Breaking input: a host that reports `H=0` (a reserve that stays low, a drift), which offers nothing, so `slot-unfilled` stays closed however long
/// the queue waits. The idle time is a stored one, written by the polls themselves: every host below is built by real polls, not by hand.
class HostIdleAlarmCoreTest {
    private static final long TEN_MINUTES = 600;
    private static final TicketId JOB = id("t00000000009");

    /// An ACTIVE host of `H_nominal` 10 that has never polled.
    private static Host fresh() {
        return Host.host(host("h1"), HostState.ACTIVE, 10, Option.some(1L), Option.none(), Option.none(), Option.none());
    }

    private static Host polled(Host host, PollBody poll, long at) {
        return host.reported(poll, Statement.statement(List.of(), List.of(), List.of(), List.of(), List.of()), at(at));
    }

    private static PollBody idle(long h) {
        return emptyPoll(1, h, h);
    }

    private static PollBody runs() {
        return poll(1, 10, 9, List.of(), List.of(JOB), List.of(), List.of());
    }

    private static PollBody prepares() {
        return poll(1, 10, 9, List.of(Accepted.accepted(JOB, 1)), List.of(), List.of(), List.of());
    }

    /// `host` after an idle poll with `h` every 30 s from `from` up to and including `to`.
    private static Host idling(Host host, long h, long from, long to) {
        var after = host;

        for (long at = from; at <= to; at += 30) {
            after = polled(after, idle(h), at);
        }
        return after;
    }

    private static List<String> alarms(Ticket ticket, Host host, long now) {
        return alarms("host-idle", ticket, host, now);
    }

    private static List<String> closed(Ticket ticket, Host host, long now) {
        return alarms("host-closed", ticket, host, now);
    }

    private static List<String> alarms(String name, Ticket ticket, Host host, long now) {
        return Alarms.list(List.of(ticket), Fleet.fleet(List.of(host)), Option.none(), List.of(), clock(0, now))
                     .stream()
                     .map(Alarm::text)
                     .filter(text -> text.startsWith(name))
                     .toList();
    }

    private static Ticket small() {
        return waiting("t00000000001", 0, 1);
    }

    /// A ticket whose deadline is past every time asked here: `small()` lapses at 3600, and a lapsed ticket waits for no host.
    private static Ticket patient(long budget) {
        return Ticket.waiting(submission("t00000000001", 0, budget, 0, 7200));
    }

    @Test
    void aHostWithNoHeadroomAndAnOldWaiter_opensPastTenMinutes_notAtTen() {
        var host = idling(fresh(), 0, 0, TEN_MINUTES);

        assertThat(alarms(small(), host, TEN_MINUTES)).isEmpty();
        assertThat(alarms(small(), host, TEN_MINUTES + 1)).containsExactly("host-idle(h1)");
    }

    @Test
    void aJobThatEndedOnAHostWithNoHeadroom_countsFromThePollThatFoundItGone() {
        var ended = idling(polled(idling(fresh(), 0, 0, 570), runs(), 600), 0, 630, 1230);

        assertThat(alarms(small(), ended, 1230)).isEmpty();
        assertThat(alarms(small(), ended, 1231)).containsExactly("host-idle(h1)");
    }

    @Test
    void aHostThatPreparesAJob_isNotIdle() {
        var preparing = polled(idling(fresh(), 10, 0, TEN_MINUTES), prepares(), TEN_MINUTES + 30);

        assertThat(alarms(small(), preparing, TEN_MINUTES + 31)).isEmpty();
    }

    @Test
    void aTicketThatHasWaitedLessThanTenMinutes_countsFromItsSubmitTime() {
        var young = Ticket.waiting(submission("t00000000001", 0, 1, 300, 7200));

        assertThat(alarms(young, idling(fresh(), 0, 0, 900), 900)).isEmpty();
        assertThat(alarms(young, idling(fresh(), 0, 0, 900), 901)).containsExactly("host-idle(h1)");
    }

    @Test
    void aTicketTheHostCannotTake_opensNothing() {
        var host = idling(fresh(), 10, 0, 900);
        var pinned = Ticket.waiting(submission("t00000000001", spec(1, false), 0, 1, 0, 7200, Option.some(host("h2"))));

        assertThat(alarms(waiting("t00000000001", 0, 11), host, 901)).as("wider than the host").isEmpty();
        assertThat(alarms(waiting("t00000000001", 0, 10), host, 901)).as("exactly the host").containsExactly("host-idle(h1)");
        assertThat(alarms(pinned, host, 901)).as("pinned to another host").isEmpty();
    }

    @Test
    void aDrainingHost_opensNothing_andItsIdleTimeStartsAtTheUndrain() {
        var draining = idling(inState(fresh(), HostState.DRAINING), 10, 0, 900);
        var undrained = polled(draining.undrained().unwrap(), idle(10), 930);

        assertThat(alarms(small(), draining, 901)).isEmpty();
        assertThat(alarms(small(), undrained, 931)).isEmpty();
    }

    @Test
    void aHostThatWasSilent_startsItsIdleTimeAgain_andASilentOneIsHostStaleOnly() {
        var silent = idling(fresh(), 10, 0, 30);

        assertThat(alarms(small(), silent, 901)).isEmpty();
        assertThat(alarms(small(), polled(silent, idle(10), 900), 901)).as("back after 870 s").isEmpty();
        assertThat(alarms(small(), idling(polled(silent, idle(10), 90), 10, 120, 630), 631)).as("60 s between polls is not silence")
                                                                                                 .containsExactly("host-idle(h1)");
    }

    @Test
    void aRebookThatAvoidsTheHost_opensNothingThere_andOneThatAvoidsAnotherDoes() {
        var host = idling(fresh(), 10, 0, 900);

        assertThat(alarms(rebookAvoiding("h1"), host, 901)).isEmpty();
        assertThat(alarms(rebookAvoiding("h2"), host, 901)).containsExactly("host-idle(h1)");
    }

    private static Ticket rebookAvoiding(String avoided) {
        var first = submission("t00000000001", 0, 1, 0, 7200);

        return Ticket.waiting(Submission.submission(first.id(), first.spec(), first.priority(), first.submittedAt(), first.deadline(), first.budget(), first.pin(),
                                                    first.source(), first.dedupKey(),
                                                    Option.some(RebookLink.rebookLink(id("original0001"), Option.some(host(avoided)), false, false))));
    }

    /// A host that was drained, ran empty and was not opened again.
    @Test
    void aHostLeftClosed_opensPastAnHour_notAtOne_andUnderItsOwnName() {
        var left = idling(inState(fresh(), HostState.DRAINING), 10, 0, 3600);

        assertThat(closed(patient(1), left, 3600)).isEmpty();
        assertThat(closed(patient(1), left, 3601)).containsExactly("host-closed(h1)");
        assertThat(alarms(patient(1), left, 3601)).isEmpty();
        assertThat(closed(patient(1), idling(fresh(), 10, 0, 3600), 3601)).as("an ACTIVE host is host-idle").isEmpty();
    }

    /// Breaking input: a host that was idle for 50 minutes when it was drained; closed for 10, it is not one somebody forgot.
    @Test
    void aHostDrainedWhileIdle_countsFromTheDrain() {
        var drained = idling(idling(fresh(), 10, 0, 3000).drained().unwrap(), 10, 3030, 6630);

        assertThat(closed(patient(1), drained, 6630)).isEmpty();
        assertThat(closed(patient(1), drained, 6631)).containsExactly("host-closed(h1)");
    }

    @Test
    void aHostLeftClosed_opensNothing_whileItFinishesAJob_orNoTicketWaitsForIt() {
        var finishing = polled(idling(inState(fresh(), HostState.DRAINING), 10, 0, 3600), runs(), 3630);
        var left = idling(inState(fresh(), HostState.DRAINING), 10, 0, 3600);

        assertThat(closed(patient(1), finishing, 3631)).isEmpty();
        assertThat(closed(patient(11), left, 3601)).as("wider than the host").isEmpty();
        assertThat(closed(Ticket.waiting(submission("t00000000001", 0, 1, 1, 7200)), left, 3601)).as("it has waited an hour, not longer").isEmpty();
    }
}
