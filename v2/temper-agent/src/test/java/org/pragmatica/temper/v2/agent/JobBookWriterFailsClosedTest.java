package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.FileTicketWrites;
import org.pragmatica.temper.v2.agent.adapter.JobBookWriter;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.Retirement;
import org.pragmatica.temper.v2.agent.book.Revocation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.EntryFixtures.ID;

/// WP9 F1 (C-WP9-UNWIRED): the writes S2 WP8 owns (`accept`, `grant`, `start`, `discardOlderThan`) are fail-closed stand-ins in the
/// production writer: they succeed only where nothing is asked of them, and otherwise fail naming what they wait for. Never yes.
class JobBookWriterFailsClosedTest {
    private static JobBookWriter writer(FakeTickets files, Path dir) {
        var tickets = BookStores.jsonStore(files);
        var stop = new ProductionWiringFixture.Stop();

        return JobBookWriter.jobBookWriter(tickets,
                                           Revocation.revocation(tickets, stop, FileTicketWrites.fileTicketWrites(dir)),
                                           Retirement.retirement(tickets, stop));
    }

    private static String message(Result<?> result) {
        var message = new StringBuilder();

        result.onSuccess(done -> {}).onFailure(cause -> message.append(cause.message()));
        return message.toString();
    }

    @Test
    void accept_failsPending(@TempDir Path dir) {
        var result = writer(FakeTickets.empty(), dir).accept(AcceptRecord.acceptRecord(ID, 7, 1L << 30));

        assertThat(message(result)).contains("pending", "accept");
    }

    @Test
    void start_failsPending(@TempDir Path dir) {
        assertThat(message(writer(FakeTickets.empty(), dir).start(ID))).contains("pending", "start");
    }

    @Test
    void grantOfAnAcceptedJob_failsPending(@TempDir Path dir) {
        var result = writer(FakeTickets.empty().accepted("t1", 7, 1L << 30), dir).grant(ID, 1, 3);

        assertThat(message(result)).contains("pending", "grant");
    }

    @Test
    void grantOfAnIdWithNoAccept_isNone(@TempDir Path dir) {
        var result = writer(FakeTickets.empty(), dir).grant(ID, 1, 3);

        assertThat(result.isSuccess()).isTrue();
        result.onSuccess(granted -> assertThat(granted).isEqualTo(Option.none()));
    }

    @Test
    void discardOlderThan_succeedsOnAnEmptyBook_andFailsPendingOtherwise(@TempDir Path dir) {
        assertThat(writer(FakeTickets.empty(), dir).discardOlderThan(2).isSuccess()).as("empty book").isTrue();
        assertThat(message(writer(FakeTickets.empty().accepted("t1", 7, 1L << 30), dir).discardOlderThan(2))).as("book with a ticket").contains("pending", "discard");
    }
}
