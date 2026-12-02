package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutateStatus;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// MU4: a mutate run is complete only when every id of the SPEC has a row with a verdict. The denominator is the spec's ids,
/// never the rows that exist.
class MutateCompletenessTest {
    private static Spec spec(String... ids) {
        return Spec.parse(Raw.mutate(List.of(ids)), 64 * Raw.GIB).unwrap();
    }

    private static MutateBlock block(MutantRow... rows) {
        return MutateBlock.mutateBlock(List.of(rows)).unwrap();
    }

    private static MutantRow row(String id, MutantOutcome outcome) {
        return MutantRow.mutantRow(id, outcome);
    }

    @Test
    void threeIds_twoRows_bothWithVerdicts_isIncompleteOne() {
        var status = MutateBlock.completeness(spec("m1", "m2", "m3"), block(row("m1", MutantOutcome.RED), row("m2", MutantOutcome.SURVIVED))).unwrap();

        assertThat(status).isInstanceOf(MutateStatus.Incomplete.class);
        assertThat(((MutateStatus.Incomplete) status).open()).isEqualTo(1);
        assertThat(((MutateStatus.Incomplete) status).outcomes()).contains(row("m3", MutantOutcome.NOT_RUN));
    }

    @Test
    void everyIdWithAVerdict_isComplete() {
        var status = MutateBlock.completeness(spec("m1", "m2", "m3"),
                                              block(row("m1", MutantOutcome.RED), row("m2", MutantOutcome.SURVIVED), row("m3", MutantOutcome.KILLED_ELSEWHERE)))
                                .unwrap();

        assertThat(status).isInstanceOf(MutateStatus.Complete.class);
    }

    @Test
    void aRowWithoutAVerdict_makesItIncomplete() {
        for (var outcome : List.of(MutantOutcome.NOT_RUN, MutantOutcome.TIMEOUT_WALL, MutantOutcome.OOM, MutantOutcome.BUILD_FAIL,
                                   MutantOutcome.COMPILE_ERROR, MutantOutcome.APPLY_INVALID)) {
            var status = MutateBlock.completeness(spec("m1", "m2"), block(row("m1", MutantOutcome.RED), row("m2", outcome))).unwrap();

            assertThat(status).as(outcome.text()).isInstanceOf(MutateStatus.Incomplete.class);
            assertThat(((MutateStatus.Incomplete) status).open()).as(outcome.text()).isEqualTo(1);
        }
    }

    @Test
    void timeoutWithVerdict_countsAsDone() {
        var status = MutateBlock.completeness(spec("m1"), block(row("m1", MutantOutcome.TIMEOUT))).unwrap();

        assertThat(status).isInstanceOf(MutateStatus.Complete.class);
    }

    @Test
    void anExtraRowOutsideTheSpec_doesNotCompleteIt() {
        var status = MutateBlock.completeness(spec("m1", "m2"), block(row("m1", MutantOutcome.RED), row("m9", MutantOutcome.RED))).unwrap();

        assertThat(status).isInstanceOf(MutateStatus.Incomplete.class);
    }

    @Test
    void completenessOfANonMutateSpec_isRefused() {
        var build = Spec.parse(Raw.build(List.of("verify")), 64 * Raw.GIB).unwrap();

        assertThat(MutateBlock.completeness(build, block()).isFailure()).isTrue();
    }
}
