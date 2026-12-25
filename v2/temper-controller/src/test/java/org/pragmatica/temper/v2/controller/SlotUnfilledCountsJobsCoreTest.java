package org.pragmatica.temper.v2.controller;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// O-1224: `slot-unfilled` on a host with free memory and no place for a job, and on an overbooked host whose really free memory moves at every poll. Breaking
/// inputs: a host at its job limit with free above 0 (nothing is wrong there), and a free that rises at each poll with no job ended (the slot is as old as before).
class SlotUnfilledCountsJobsCoreTest {
    private static final Option<Overbook> PAIR = Option.some(Overbook.overbook(150, 6).unwrap());

    private static List<Ticket> running(String host, int jobs) {
        return new ArrayList<>(IntStream.range(0, jobs).mapToObj(i -> Fixtures.running(host + "job000000" + i, host, 1)).toList());
    }

    private static List<String> alarms(List<Ticket> tickets, List<Host> hosts, long now) {
        return Alarms.list(tickets, Fleet.fleet(hosts), Option.none(), List.of(), clock(0, now))
                     .stream()
                     .map(Alarm::text)
                     .filter(text -> text.startsWith(Alarms.SLOT_UNFILLED))
                     .toList();
    }

    private static List<String> alarmsWith(int jobs, Host host) {
        var tickets = running("h1", jobs);

        tickets.add(waiting("late00000000", 0, 1));

        return alarms(tickets, List.of(host), 40);
    }

    @Test
    void aHostAtItsJobLimit_opensNothing_andOneJobFewerOpensTheAlarm() {
        var plain = active("h1", 100, 1, 39, 100, 50);
        var overbooked = plain.withOverbook(PAIR);

        assertThat(alarmsWith(5, plain)).isEmpty();
        assertThat(alarmsWith(4, plain)).containsExactly("slot-unfilled(h1)");
        assertThat(alarmsWith(6, overbooked)).isEmpty();
        assertThat(alarmsWith(5, overbooked)).containsExactly("slot-unfilled(h1)");
    }

    /// The alarm asks the rule what the host's own poll asks it, and a poll does not count the places the jobs of another host take (only their fixed ports): h2 looks
    /// like the place for the head, so the ticket behind it is offered on h1, which has left it waiting.
    @Test
    void theJobsOfAnotherHost_takeNoPlaceHere_asInThePollOfTheHost() {
        var tickets = running("h2", 5);

        tickets.add(waiting("head00000000", 9, 80));
        tickets.add(waiting("late00000000", 0, 1));

        assertThat(alarms(tickets, List.of(active("h1", 200, 1, 39, 200, 50), active("h2", 100, 1, 39, 100, 90)), 40)).contains("slot-unfilled(h1)");
    }

    private static Host polled(Host host, long free, long now) {
        return ((Answered) PollRound.round(host, poll(1, 100, free, List.of(), List.of(), List.of(), List.of()), List.of(), Fleet.fleet(List.of(host)), clock(0, now))).host();
    }

    private static Option<UtcInstant> released(Host host) {
        return host.report().flatMap(Report::releasedAt);
    }

    private static Host pollingWithNoise(Host host) {
        return polled(polled(polled(polled(host, 40, 5), 42, 15), 41, 25), 47, 35);
    }

    @Test
    void noiseInTheFree_ofAnOverbookedHost_doesNotMuteTheAlarm() {
        var noisy = pollingWithNoise(fresh().withOverbook(PAIR));

        assertThat(released(noisy)).isEqualTo(Option.some(at(5)));
        assertThat(alarms(List.of(waiting("late00000000", 0, 1)), List.of(noisy), 40)).containsExactly("slot-unfilled(h1)");
    }

    @Test
    void aRiseOfTheFree_ofAHostWithoutAPair_isARelease_asBefore() {
        var filling = pollingWithNoise(fresh());

        assertThat(released(filling)).isEqualTo(Option.some(at(35)));
        assertThat(alarms(List.of(waiting("late00000000", 0, 1)), List.of(filling), 40)).isEmpty();
    }

    /// A host that has not polled yet: the first report starts the slot's age, with a pair and without.
    private static Host fresh() {
        return Host.host(host("h1"), HostState.ACTIVE, 100, Option.some(1L), Option.none(), Option.none(), Option.none());
    }
}
