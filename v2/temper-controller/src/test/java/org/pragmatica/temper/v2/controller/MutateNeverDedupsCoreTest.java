package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.Dedup.Candidate;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// VR8 (design-v2-r2 :512-514): a `mutate` submit never dedups, so two identical mutate submits are two tickets. Breaking input: an
/// ingested `PASSED` record of the very same mutate spec is on the board; the second submit still has no key and so no target.
class MutateNeverDedupsCoreTest {
    @Test
    void aMutateSubmit_hasNoKey_andNeverHitsAnIngestedPassedRecordOfTheSameSpec() {
        var mutate = mutateSpec();
        var record = Candidate.candidate(DedupIsLoudCoreTest.ingested("t00000000001"), Option.some(Verdict.Passed.passed()));
        var fleet = Fleet.fleet(List.of(active("h1", 10, 1, 0)));

        assertThat(mutate.kind()).isEqualTo(JobKind.MUTATE);
        assertThat(mutate.dedupKey("v1", Option.none())).isEqualTo(Option.none());
        assertThat(Dedup.target(mutate.dedupKey("v1", Option.none()), List.of(record), fleet, clock(0, 10))).isEqualTo(Option.none());
    }

    private static Spec mutateSpec() {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper",
                                          SHA,
                                          "mutate",
                                          List.of("compile"),
                                          List.of(),
                                          List.of(),
                                          Option.none(),
                                          1,
                                          false,
                                          List.of("m1"),
                                          false,
                                          "host",
                                          Option.none()),
                          64L * 1024 * 1024 * 1024)
                   .unwrap();
    }
}
