package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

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

    /// #80 (design 7.1): a run is identified by its ticket id, never by its start second. Two records that began in the same
    /// second are two records, each found under its own id.
    @Test
    void twoRecordsOfTheSameSecond_areTwoRecordsUnderTheirOwnIds() {
        var first = Rec.rec().id("t00000000001").build();
        var second = Rec.rec().id("t00000000002").build();
        var byId = Stream.of(first, second).collect(Collectors.toMap(TicketRecord::id, record -> record));

        assertThat(first.startedAt()).isEqualTo(second.startedAt());
        assertThat(first).isNotEqualTo(second);
        assertThat(byId).hasSize(2);
        assertThat(byId.get(TicketId.ticketId("t00000000002").unwrap())).isSameAs(second);
    }

    /// #107: a refused duplicate is a record of its own id and leaves the earlier record's rc where it was.
    @Test
    void aRefusedDuplicate_isItsOwnRecord_andLeavesTheOldRcAlone() {
        var old = Rec.rec().exited(3).id("t00000000001").build();
        var refusal = (SpecError.Refused) Spec.parse(Raw.build(List.of("verify", "-Dtest=X")), 64 * Raw.GIB).fold(cause -> cause, spec -> null);
        var duplicate = TicketRecord.refused(TicketId.ticketId("t00000000002").unwrap(), refusal, "agent-1", Rec.T);

        assertThat(duplicate.id()).isNotEqualTo(old.id());
        assertThat(duplicate.rc().isPresent()).isFalse();
        assertThat(old.rc()).isEqualTo(Option.some(3));
        assertThat(VerdictRules.verdict(old).unwrap().text()).isEqualTo("FAILED(rc)");
    }

    @Test
    void ticketIds_areComparedCaseSensitively() {
        assertThat(TicketId.ticketId("t00000000001").unwrap()).isEqualTo(TicketId.ticketId("t00000000001").unwrap());
        assertThat(TicketId.ticketId("t00000000001").unwrap()).isNotEqualTo(TicketId.ticketId("u00000000001").unwrap());
    }
}
