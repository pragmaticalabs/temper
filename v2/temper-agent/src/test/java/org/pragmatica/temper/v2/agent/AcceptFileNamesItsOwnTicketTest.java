package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.JobBook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;
import static org.pragmatica.temper.v2.agent.BookFixture.SEQ;

/// D448, D761: `tickets/<id>/accept.json` is the accept of the ticket whose directory it is in, so the `id` it states is that
/// directory's name; a file that states another ticket's id is unreadable, never a book entry counted under one id or the other.
class AcceptFileNamesItsOwnTicketTest {
    private static FakeTickets misfiled() {
        return FakeTickets.empty().file("a1", BookPaths.ACCEPT, BookStores.acceptText(AcceptRecord.acceptRecord(FakeTickets.id("b2"), SEQ, GIB)).unwrap());
    }

    @Test
    void anAcceptFileThatStatesItsDirectorysIdIsRead() {
        var tickets = FakeTickets.empty().accepted("a1", SEQ, GIB);

        assertThat(JobBook.jobBook(BookStores.jsonStore(tickets)).unwrap().find(FakeTickets.id("a1")).isPresent()).isTrue();
    }

    @Test
    void anAcceptFileThatStatesAnotherIdFailsTheBook() {
        assertThat(JobBook.jobBook(BookStores.jsonStore(misfiled())).isFailure()).isTrue();
    }

    @Test
    void anAcceptFileThatStatesAnotherIdFailsTheStoreRead() {
        assertThat(BookStores.jsonStore(misfiled()).accept(FakeTickets.id("a1")).isFailure()).isTrue();
    }

    @Test
    void anAcceptFileThatStatesAnotherIdFailsTheDecisionAndTheStanding(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), misfiled());

        assertThat(admission.decide(BookFixture.offer("b2", GIB), Option.none()).isFailure()).isTrue();
        assertThat(admission.standing().isFailure()).isTrue();
    }
}
