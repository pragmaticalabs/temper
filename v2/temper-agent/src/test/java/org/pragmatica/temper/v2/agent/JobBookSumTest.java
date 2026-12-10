package org.pragmatica.temper.v2.agent;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.JobBook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;

/// D761 (R12-8): `book = sum b(accept.json or grant.json, not sealed)`.
class JobBookSumTest {
    private static JobBook read(FakeTickets tickets) {
        return JobBook.jobBook(BookStores.jsonStore(tickets)).unwrap();
    }

    private static boolean fails(FakeTickets tickets) {
        return JobBook.jobBook(BookStores.jsonStore(tickets)).isFailure();
    }

    @Test
    void anEmptyStoreIsAnEmptyBook() {
        var book = read(FakeTickets.empty());

        assertThat(book.sum()).isZero();
        assertThat(book.entries()).isEmpty();
    }

    @Test
    void anAcceptedTicketCounts() {
        assertThat(read(FakeTickets.empty().accepted("a00000000001", 1, 3 * GIB)).sum()).isEqualTo(3 * GIB);
    }

    @Test
    void aGrantedTicketCounts() {
        assertThat(read(FakeTickets.empty().granted("g00000000001", 2 * GIB)).sum()).isEqualTo(2 * GIB);
    }

    @Test
    void aTicketWithBothFilesCountsOnce() {
        var book = read(FakeTickets.empty().accepted("a00000000001", 1, 3 * GIB).granted("a00000000001", 3 * GIB));

        assertThat(book.sum()).isEqualTo(3 * GIB);
        assertThat(book.entries()).hasSize(1);
    }

    @Test
    void aSealedTicketDoesNotCountWhateverFilesItKeeps() {
        var tickets = FakeTickets.empty().accepted("a00000000001", 1, 3 * GIB).sealed("a00000000001").granted("g00000000001", 2 * GIB).sealed("g00000000001").accepted("a00000000002", 2, GIB);

        assertThat(read(tickets).sum()).isEqualTo(GIB);
    }

    @Test
    void aDirectoryWithNeitherFileDoesNotCount() {
        assertThat(read(FakeTickets.empty().bare("b00000000001").sealed("b00000000002")).sum()).isZero();
    }

    @Test
    void onlyATicketWithAGrantNamesAJobCgroup() {
        var book = read(FakeTickets.empty().accepted("a00000000001", 1, GIB).granted("g00000000001", GIB));

        assertThat(book.jobCgroups(BookFixture.AGENT_CG)).containsExactly(BookFixture.AGENT_CG.jobCgroup(FakeTickets.id("g00000000001")));
    }

    @Test
    void theEntriesKeepTheDirectoryIdAndTheStatedBudget() {
        var book = read(FakeTickets.empty().accepted("a00000000001", 1, 3 * GIB).granted("g00000000001", 2 * GIB));

        assertThat(book.entries().stream().map(entry -> entry.id().value() + ":" + entry.budget() + ":" + entry.running()).toList())
                .isEqualTo(List.of("a00000000001:" + 3 * GIB + ":false", "g00000000001:" + 2 * GIB + ":true"));
    }

    @Test
    void aBudgetThatIsNotAboveZeroFailsTheRead() {
        assertThat(fails(FakeTickets.empty().accepted("a00000000001", 1, 0))).isTrue();
        assertThat(fails(FakeTickets.empty().granted("g00000000001", -5))).isTrue();
    }

    @Test
    void aFileThatIsNotTheRecordFailsTheRead() {
        assertThat(fails(FakeTickets.empty().file("a00000000001", BookPaths.ACCEPT, "not json"))).isTrue();
    }
}
