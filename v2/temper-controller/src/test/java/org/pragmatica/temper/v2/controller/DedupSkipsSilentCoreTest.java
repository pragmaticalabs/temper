package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.Dedup.Candidate;
import org.pragmatica.temper.v2.controller.Dedup.DedupOf;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 6 "Each reader of host silence has one row" (IB5, S3.md), the dedup reader. Breaking input: a dedup onto a silent
/// ticket: a running ticket whose host is silent is no target (the submit gets its own ticket); an ingested `PASSED` record is
/// still one, a record is not silent. Letting dedup hit the silent ticket would hand the submitter a wait that never ends. The
/// Terra IT `DedupSkipsSilentTest` is a later lane's.
class DedupSkipsSilentCoreTest {
    private final Fleet fleet = Fleet.fleet(List.of(active("h1", 10, 1, 0)));

    @Test
    void aRunningTicketOfASilentHost_isNoTarget() {
        var silentOne = Candidate.candidate(running("t00000000001", "h1", 1), Option.none());

        assertThat(Dedup.target(spec(1, false).dedupKey("v1", Option.none()), List.of(silentOne), fleet, clock(0, 61))).isEqualTo(Option.none());
    }

    @Test
    void theSameTicket_beforeTheHostIsSilent_isTheTarget() {
        var live = Candidate.candidate(running("t00000000001", "h1", 1), Option.none());

        assertThat(Dedup.target(spec(1, false).dedupKey("v1", Option.none()), List.of(live), fleet, clock(0, 60)))
            .isEqualTo(Option.some(DedupOf.dedupOf(id("t00000000001"))));
    }

    @Test
    void aSilentTicketIsSkipped_inFavourOfALiveOne() {
        var otherFleet = Fleet.fleet(List.of(active("h1", 10, 1, 0), active("h2", 10, 1, 100)));
        var silentOne = Candidate.candidate(running("t00000000001", "h1", 1), Option.none());
        var liveOne = Candidate.candidate(running("t00000000002", "h2", 1), Option.none());

        assertThat(Dedup.target(spec(1, false).dedupKey("v1", Option.none()), List.of(silentOne, liveOne), otherFleet, clock(0, 120)))
            .isEqualTo(Option.some(DedupOf.dedupOf(id("t00000000002"))));
    }

    @Test
    void anIngestedPassedRecord_ofASilentHost_isStillATarget() {
        var record = Candidate.candidate(DedupIsLoudCoreTest.ingested("t00000000001"), Option.some(Verdict.Passed.passed()));

        assertThat(Dedup.target(spec(1, false).dedupKey("v1", Option.none()), List.of(record), fleet, clock(0, 600)))
            .isEqualTo(Option.some(DedupOf.dedupOf(id("t00000000001"))));
    }
}
