package org.pragmatica.temper.v2.controller;

import java.util.List;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.ControllerError.OverbookBelowFloor;
import org.pragmatica.temper.v2.controller.ControllerError.OverbookOutOfRange;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.GIB;
import static org.pragmatica.temper.v2.controller.Fixtures.failureOf;

/// O-1224: the pair (percent, jobs) of a host. Breaking inputs: each bound and the value beyond it, a number too wide for an int, a host below the floor or
/// not known yet, and a copy of the host that drops the pair (the next answer would then end overbooking by itself).
class OverbookOfAHostCoreTest {
    private static final UtcInstant NOW = Fixtures.T0;
    private static final Overbook PAIR = Overbook.overbook(150, 6).unwrap();

    private static Host host(HostState state, long hNominal) {
        return Host.host(Fixtures.host("cloudbb-20"), state, hNominal, Option.some(3L), Option.some(NOW), Option.none(), Option.none());
    }

    @ParameterizedTest
    @CsvSource({"100,1", "175,12", "150,6"})
    void aPairInsideItsBounds_isTaken(long percent, long jobs) {
        var pair = Overbook.overbook(percent, jobs).unwrap();

        assertThat(pair.percent()).isEqualTo((int) percent);
        assertThat(pair.jobs()).isEqualTo((int) jobs);
    }

    @ParameterizedTest
    @CsvSource({"99,6", "176,6", "150,0", "150,13", "4294967446,6", "150,4294967302", "-150,6"})
    void aValueOutOfBounds_isRefused_withBothNumbersAndTheBounds(long percent, long jobs) {
        var refused = failureOf(Overbook.overbook(percent, jobs));

        assertThat(refused).isInstanceOf(OverbookOutOfRange.class);
        assertThat(refused.message()).contains(percent + " percent", jobs + " jobs", "100 to 175", "1 to 12");
    }

    @Test
    void aHostAtTheFloor_isOverbooked() {
        assertThat(host(HostState.ACTIVE, 20 * GIB).overbooked(PAIR).unwrap().overbook()).isEqualTo(Option.some(PAIR));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 12_025_908_428L, 21_474_836_479L})
    void aHostBelowTheFloor_orNotKnownYet_isRefused_andTheTextSaysWhy(long hNominal) {
        var refused = failureOf(host(HostState.ACTIVE, hNominal).overbooked(PAIR));

        assertThat(refused).isInstanceOf(OverbookBelowFloor.class);
        assertThat(refused.message()).contains("cloudbb-20", "below 20 GiB", "shared machine");
    }

    @Test
    void theJobLimit_isThePairs_andWithoutAPairTodays() {
        var small = host(HostState.ACTIVE, 25 * GIB);
        var large = host(HostState.ACTIVE, 57 * GIB);

        assertThat(List.of(Admission.maxJobs(small), Admission.maxJobs(large))).containsExactly(5L, 8L);
        assertThat(List.of(Admission.maxJobs(small.withOverbook(Option.some(PAIR))), Admission.maxJobs(large.withOverbook(Option.some(PAIR)))))
            .containsExactly(6L, 6L);
    }

    @Test
    void everyCopyOfAHost_keepsThePair() {
        var active = host(HostState.ACTIVE, 25 * GIB).withOverbook(Option.some(PAIR));
        var draining = active.drained().unwrap();
        var retired = draining.retired().unwrap();
        List<UnaryOperator<Host>> copies = List.of(host -> host.reserved(Fixtures.id("head00000000"), NOW),
                                                   host -> host.unreserved(NOW),
                                                   host -> host.withTunnel(TunnelEvent.starting(NOW)),
                                                   host -> host.asPolled(Fixtures.emptyPoll(3, 25 * GIB, GIB)),
                                                   host -> answered(host).host());

        assertThat(copies).allSatisfy(copy -> assertThat(copy.apply(active).overbook()).isEqualTo(Option.some(PAIR)));
        assertThat(List.of(draining, draining.undrained().unwrap(), retired, retired.readmitted().unwrap()))
            .allSatisfy(copy -> assertThat(copy.overbook()).isEqualTo(Option.some(PAIR)));
        assertThat(retired.readmitted().unwrap().polled()).isInstanceOfSatisfying(HostPoll.Admitted.class,
                                                                                  admitted -> assertThat(admitted.host().overbook()).isEqualTo(Option.some(PAIR)));
    }

    /// The host as a poll leaves it (`Host.reported`): the row that is written, so a pair dropped there is gone from the table.
    private static PollRound.Answered answered(Host host) {
        return (PollRound.Answered) PollRound.round(host, Fixtures.emptyPoll(3, 25 * GIB, GIB), List.of(), Fleet.fleet(List.of(host)), Fixtures.clock(0, 1));
    }
}
