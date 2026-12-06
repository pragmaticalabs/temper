package org.pragmatica.temper.v2.temperd.admin;

import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// The race tests' ticket ids: index 1 and index 10 were the same id once (the index was written unpadded, then cut at 12
/// characters), so two offers of one round shared a row. Every index must be its own id, and every id a `TicketId`.
class RaceTicketsTest {
    @Test
    void index1AndIndex10AreDifferentIds() {
        assertThat(RaceTickets.ticketOf("sub00", 1)).isNotEqualTo(RaceTickets.ticketOf("sub00", 10));
        assertThat(RaceTickets.ticketOf("up00", 1)).isNotEqualTo(RaceTickets.ticketOf("up00", 10));
    }

    @Test
    void everyIndexOfARoundIsADistinctIdThatParsesAsATicketId() {
        var ids = IntStream.range(0, 10_000).mapToObj(index -> RaceTickets.ticketOf("sub00", index)).toList();

        assertThat(ids).doesNotHaveDuplicates();
        assertThat(ids).allSatisfy(id -> assertThat(TicketId.ticketId(id).isSuccess()).as(id).isTrue());
    }

    @Test
    void anIndexBeyondTheRoomIsRefusedAsATicketIdNotCutIntoAnotherId() {
        assertThat(TicketId.ticketId(RaceTickets.ticketOf("up00", 100_000_000)).isFailure()).isTrue();
    }
}
