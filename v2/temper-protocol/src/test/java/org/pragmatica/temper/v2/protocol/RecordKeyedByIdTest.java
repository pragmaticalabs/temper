package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;

import static org.assertj.core.api.Assertions.assertThat;

/// The mutate block is keyed by mutant id: a second row for one id is refused (so a row is never counted twice), and a
/// row is found by id whatever the order it arrived in.
class RecordKeyedByIdTest {
    @Test
    void secondRowForOneId_isRefused() {
        var rows = List.of(MutantRow.mutantRow("m1", MutantOutcome.RED), MutantRow.mutantRow("m1", MutantOutcome.SURVIVED));

        assertThat(MutateBlock.mutateBlock(rows).isFailure()).isTrue();
    }

    @Test
    void rowsAreFoundById_inAnyOrder() {
        var block = MutateBlock.mutateBlock(List.of(MutantRow.mutantRow("m2", MutantOutcome.SURVIVED), MutantRow.mutantRow("m1", MutantOutcome.RED)))
                               .unwrap();

        assertThat(block.outcomeOf("m1")).isEqualTo(MutantOutcome.RED);
        assertThat(block.outcomeOf("m2")).isEqualTo(MutantOutcome.SURVIVED);
        assertThat(block.outcomeOf("m3")).isEqualTo(MutantOutcome.NOT_RUN);
    }
}
