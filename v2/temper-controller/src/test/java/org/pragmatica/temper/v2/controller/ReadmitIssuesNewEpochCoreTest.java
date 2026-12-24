package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.ControllerError.HostTransitionRefused;
import org.pragmatica.temper.v2.controller.PollRound.Answered;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 6 (S3.md, design 3.2): `readmit` of a retired host. Breaking input: a poll that still carries the retired epoch after
/// the readmit. The readmit moves the row to `NEW`, the next poll issues the next epoch (a number is never reused), and ids the
/// old epoch held are stated from their rows against the new one. The Terra IT `ReadmitIssuesNewEpochTest` is a later lane's.
class ReadmitIssuesNewEpochCoreTest {
    private final Host retired = active("h1", 10, 1, 0).retired().unwrap();

    @Test
    void aFirstPoll_issuesEpochOne_andLeavesTheHostClosed() {
        var admitted = (HostPoll.Admitted) Host.newHost(host("h1"), 10).polled();

        assertThat(admitted.issued()).isEqualTo(Option.some(1L));
        assertThat(admitted.host().state()).isEqualTo(HostState.DRAINING);
    }

    @Test
    void readmit_movesToNew_andTheNextPollIssuesTheNextEpoch() {
        var readmitted = retired.readmitted().unwrap();
        var admitted = (HostPoll.Admitted) readmitted.polled();

        assertThat(readmitted.state()).isEqualTo(HostState.NEW);
        assertThat(admitted.issued()).isEqualTo(Option.some(2L));
        assertThat(admitted.host().state()).as("closed until an operator opens it, temper#603").isEqualTo(HostState.DRAINING);
        assertThat(admitted.host().liveEpoch()).isEqualTo(Option.some(2L));
    }

    @Test
    void aPollOfTheOldEpoch_afterReadmit_isAnsweredFromTheNewEpoch_andOldHeldIdsAreRevoked() {
        var readmitted = retired.readmitted().unwrap();
        var stale = running("t00000000001", "h1", 1);
        var round = (Answered) PollRound.round(readmitted, holding(1, id("t00000000001")), List.of(stale), Fleet.fleet(List.of(readmitted)), clock(0, 10));

        assertThat(round.issued()).isEqualTo(Option.some(2L));
        assertThat(round.statement().revoked()).containsExactly(id("t00000000001"));
        assertThat(round.statement().running()).isEmpty();
    }

    @Test
    void readmitOfALiveHost_hasNoRow() {
        assertThat(failureOf(active("h1", 10, 1, 0).readmitted())).isInstanceOf(HostTransitionRefused.class);
    }

    @Test
    void drainAndUndrain_followTheirRows() {
        var draining = active("h1", 10, 1, 0).drained().unwrap();

        assertThat(draining.state()).isEqualTo(HostState.DRAINING);
        assertThat(draining.undrained().unwrap().state()).isEqualTo(HostState.ACTIVE);
        assertThat(failureOf(draining.drained())).isInstanceOf(HostTransitionRefused.class);
        assertThat(failureOf(active("h1", 10, 1, 0).undrained())).isInstanceOf(HostTransitionRefused.class);
    }
}
