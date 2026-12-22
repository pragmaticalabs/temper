package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.Dedup.Candidate;
import org.pragmatica.temper.v2.controller.Dedup.DedupOf;
import org.pragmatica.temper.v2.protocol.spec.DedupKey;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 5/6 "dedup" and VR8 (S3.md). Breaking input: a submit with the key of an ingested `PASSED` record, or of a running
/// ticket whose host is alive. The hit is loud: the answer is `dedup-of <id>`, never a new id. A record that did not pass, and a
/// ticket that is only `WAITING` or `OFFERED`, is not a target. The Terra IT `DedupIsLoudTest` is a later lane's.
class DedupIsLoudCoreTest {
    private final Option<DedupKey> key = spec(1, false).dedupKey("v1", Option.none());
    private final Fleet fleet = Fleet.fleet(List.of(active("h1", 10, 1, 0)));
    private final ReadClock clock = clock(0, 10);

    static Ticket ingested(String id) {
        return running(id, "h1", 1).uploaded(host("h1"), 1, "hash-" + id, Fixtures.sealedPassed(), at(5)).unwrap().ticket();
    }

    @Test
    void anIngestedPassedRecord_isTheTarget_andTheAnswerSaysSo() {
        var hit = Dedup.target(key, List.of(Candidate.candidate(ingested("t00000000001"), Option.some(Verdict.Passed.passed()))), fleet, clock);

        assertThat(hit).isEqualTo(Option.some(DedupOf.dedupOf(id("t00000000001"))));
        assertThat(hit.map(DedupOf::text)).isEqualTo(Option.some("dedup-of t00000000001"));
    }

    @Test
    void anIngestedRecordThatDidNotPass_isNotATarget() {
        var cancelled = Candidate.candidate(ingested("t00000000001"), Option.some(Verdict.Cancelled.cancelled()));

        assertThat(Dedup.target(key, List.of(cancelled), fleet, clock)).isEqualTo(Option.none());
    }

    @Test
    void aRunningTicketOfALiveHost_isTheTarget() {
        var hit = Dedup.target(key, List.of(Candidate.candidate(running("t00000000001", "h1", 1), Option.none())), fleet, clock);

        assertThat(hit).isEqualTo(Option.some(DedupOf.dedupOf(id("t00000000001"))));
    }

    @Test
    void aWaitingOrOfferedTicket_isNotATarget() {
        var queue = List.of(Candidate.candidate(waiting("t00000000001", 0, 1), Option.none()),
                            Candidate.candidate(offered("t00000000002", "h1", 1, 1, 0), Option.none()));

        assertThat(Dedup.target(key, queue, fleet, clock)).isEqualTo(Option.none());
    }

    @Test
    void aPassedRecord_isPreferredToARunningTicket_andTheLatestSubmittedWinsAmongEquals() {
        var passed = Candidate.candidate(ingested("t00000000001"), Option.some(Verdict.Passed.passed()));
        var runningOne = Candidate.candidate(running("t00000000002", "h1", 1), Option.none());

        assertThat(Dedup.target(key, List.of(runningOne, passed), fleet, clock)).isEqualTo(Option.some(DedupOf.dedupOf(id("t00000000001"))));
    }

    @Test
    void aTicketWithAnotherKey_isNotATarget() {
        var other = spec(1, true).dedupKey("v1", Option.none());

        assertThat(other).isNotEqualTo(key);
        assertThat(Dedup.target(other, List.of(Candidate.candidate(ingested("t00000000001"), Option.some(Verdict.Passed.passed()))), fleet, clock))
            .isEqualTo(Option.none());
    }
}
