package org.pragmatica.temper.v2.agent;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.book.BookEntry;
import org.pragmatica.temper.v2.agent.book.JobBook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;

/// G-h (C-S2-WP3-GAPS): the book's type is keyed by id, so a second entry for the same id cannot be built and no sum can count an
/// id twice.
class JobBookKeyedByIdTest {
    private static BookEntry entry(String id, long budget) {
        return BookEntry.bookEntry(FakeTickets.id(id), Option.some(BookFixture.SEQ), budget, false).unwrap();
    }

    @Test
    void twoEntriesForOneIdCannotBeBuilt() {
        assertThat(JobBook.jobBook(List.of(entry("t00000000001", GIB), entry("t00000000001", 2 * GIB))).isFailure()).isTrue();
    }

    @Test
    void theSameEntryTwiceCannotBeBuiltEither() {
        assertThat(JobBook.jobBook(List.of(entry("t00000000001", GIB), entry("t00000000001", GIB))).isFailure()).isTrue();
    }

    @Test
    void entriesOfDistinctIdsBuildAndSumOncePerId() {
        var book = JobBook.jobBook(List.of(entry("t00000000001", GIB), entry("t00000000002", 2 * GIB))).unwrap();

        assertThat(book.sum()).isEqualTo(3 * GIB);
        assertThat(book.entries()).hasSize(2);
    }

    @Test
    void anEntryIsFoundByItsId() {
        var book = JobBook.jobBook(List.of(entry("t00000000001", GIB), entry("t00000000002", 2 * GIB))).unwrap();

        assertThat(book.find(FakeTickets.id("t00000000002")).map(BookEntry::budget)).isEqualTo(Option.some(2 * GIB));
        assertThat(book.find(FakeTickets.id("t00000000003"))).isEqualTo(Option.none());
    }
}
