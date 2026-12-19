package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.Dedup.Candidate;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// VR8 (S3.md "Dedup": never on `repeat`). Breaking input: a submit with `--repeat` above one has no dedup key, so it never
/// hits, even against an ingested `PASSED` record of the same spec. The Terra IT `RepeatNeverDedupsTest` is a later lane's.
class RepeatNeverDedupsCoreTest {
    @Test
    void aRepeatSubmit_hasNoKey_andNeverHits() {
        var repeating = spec(2, false);
        var record = Candidate.candidate(DedupIsLoudCoreTest.ingested("t00000000001"), Option.some(Verdict.Passed.passed()));
        var fleet = Fleet.fleet(List.of(active("h1", 10, 1, 0)));

        assertThat(repeating.dedupKey("v1", Option.none())).isEqualTo(Option.none());
        assertThat(Dedup.target(repeating.dedupKey("v1", Option.none()), List.of(record), fleet, clock(0, 10))).isEqualTo(Option.none());
    }
}
