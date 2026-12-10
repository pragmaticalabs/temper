package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.JobBook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;
import static org.pragmatica.temper.v2.agent.BookFixture.SEQ;

/// C-S2-WP3-GAPS, running flag: a ticket with a `grant.json` is running, so its job cgroup is named and subtracted from the
/// residue, whether or not its `accept.json` is still there. It counts once in the book either way.
class GrantedTicketRunsWhateverElseItKeepsTest {
    @Test
    void aTicketWithAcceptAndGrantIsRunning() {
        var book = JobBook.jobBook(BookStores.jsonStore(FakeTickets.empty().accepted("a00000000001", SEQ, 3 * GIB).granted("a00000000001", 3 * GIB))).unwrap();

        assertThat(book.entries()).hasSize(1);
        assertThat(book.entries().get(0).running()).isTrue();
        assertThat(book.jobCgroups(BookFixture.AGENT_CG)).containsExactly(BookFixture.AGENT_CG.jobCgroup(FakeTickets.id("a00000000001")));
        assertThat(book.sum()).isEqualTo(3 * GIB);
    }

    @Test
    void anAcceptOnlyTicketIsNotRunning() {
        var book = JobBook.jobBook(BookStores.jsonStore(FakeTickets.empty().accepted("a00000000001", SEQ, 3 * GIB))).unwrap();

        assertThat(book.entries().get(0).running()).isFalse();
        assertThat(book.jobCgroups(BookFixture.AGENT_CG)).isEmpty();
    }

    @Test
    void aTicketWithAcceptAndGrantHasItsCgroupSubtractedOnce(@TempDir Path root) {
        var host = BookFixture.host(root, BookFixture.DEFAULT_QUEUE_MAX, BookFixture.DEFAULT_MEM_TOTAL, Map.of("t00000000001", 2 * GIB));
        var admission = BookFixture.admission(host, FakeTickets.empty().accepted("t00000000001", SEQ, 2 * GIB).granted("t00000000001", 2 * GIB));
        var standing = admission.standing().unwrap();

        assertThat(standing.residue()).isEqualTo(BookFixture.HOLDER);
        assertThat(standing.h()).isEqualTo(8 * GIB);
        assertThat(standing.book()).isEqualTo(2 * GIB);
    }
}
