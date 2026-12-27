package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.PollRound.Answered;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// The operator's memory limit of a host: the largest job the host is offered is the limit, not its `H`, also in the poll before the agent knows of it.
class MemoryLimitCoreTest {
    private static Host host(Option<Long> limit) {
        var fresh = Host.newHost(Fixtures.host("h1"), 0);
        var first = (Answered) PollRound.round(fresh, emptyPoll(1, 8, 8), List.of(), Fleet.fleet(List.of(fresh)), clock(0, 10));

        return first.host().undrained().unwrap().withMemoryLimit(limit);
    }

    private static int offers(Host host, long budget) {
        return offers(host, 8, budget);
    }

    private static int offers(Host host, long free, long budget) {
        return ((Answered) PollRound.round(host, emptyPoll(1, 8, free), List.of(waiting("w00000000001", 0, budget)), Fleet.fleet(List.of(host)), clock(0, 10)))
            .admission().offers().size();
    }

    @Test
    void theCapacityIsTheSmallerOfTheTwo() {
        assertThat(host(Option.none()).capacity()).isEqualTo(8);
        assertThat(host(Option.some(5L)).capacity()).isEqualTo(5);
        assertThat(host(Option.some(9L)).capacity()).isEqualTo(8);
    }

    @Test
    void aJobAboveTheLimit_isNotOffered_andOneAtTheLimitIs() {
        assertThat(offers(host(Option.some(5L)), 6)).isZero();
        assertThat(offers(host(Option.some(5L)), 5)).isEqualTo(1);
        assertThat(offers(host(Option.none()), 6)).isEqualTo(1);
    }

    /// The agent still reports the 8 it had before the limit: of its 6 free, 3 are above the limit.
    @Test
    void whatIsAboveTheLimit_isTakenOffTheFreeOfTheFirstPoll() {
        var host = host(Option.some(5L));

        assertThat(offers(host, 6, 4)).isZero();
        assertThat(offers(host, 6, 3)).isEqualTo(1);
    }

    @Test
    void theLimitSurvivesAPoll() {
        var host = host(Option.some(5L));

        assertThat(((Answered) PollRound.round(host, emptyPoll(1, 5, 5), List.of(), Fleet.fleet(List.of(host)), clock(0, 10))).host().memoryLimit())
            .isEqualTo(Option.some(5L));
    }
}
