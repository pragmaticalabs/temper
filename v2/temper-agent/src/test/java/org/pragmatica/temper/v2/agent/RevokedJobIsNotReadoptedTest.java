package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.FileTicketWrites;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.JobBook;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.book.TicketWrites;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.temper.v2.agent.EntryFixtures.ID;
import static org.pragmatica.temper.v2.agent.EntryFixtures.OTHER;

/// WP12a (IB1 step 4, gap-triage row 25): `revoked[]` deletes `accept.json`. Without the delete, a revoked job is in the book
/// after an agent restart, is listed under `accepted[]` again (IB2: `accept.json` only, stated neither or none yet, is kept) and
/// can run twice. The ticket directories are real files in a temp directory; the book is read from them after the poll and
/// again by a second loop, the restart.
class RevokedJobIsNotReadoptedTest {
    private static final long B = 1L << 30;

    /// A ticket directory as the agent's host adapter sees it: reads through the host-file seam, three-way.
    private record Dir(Path root, List<TicketId> ids) implements TicketFiles {
        @Override
        public Result<List<TicketId>> tickets() {
            return success(ids);
        }

        @Override
        public Result<Option<String>> find(TicketId id, String file) {
            return HostAdapters.rootedFiles(root).find("/" + id.value() + "/" + file);
        }
    }

    /// The agent's book over the directories, revoking through the write seam: what WP8's job book delegates to.
    private static final class WritingBook extends EntryFixtures.RecordingBook {
        private final TicketWrites writes;

        WritingBook(EntryFixtures.Calls calls, TicketWrites writes) {
            super(calls, List.of());
            this.writes = writes;
        }

        @Override
        public Result<Unit> revoke(TicketId id) {
            return writes.deleteAccept(id);
        }
    }

    private static void ticket(Path root, TicketId id, boolean withGrant) throws IOException {
        var dir = Files.createDirectories(root.resolve(id.value()));
        Files.writeString(dir.resolve(BookPaths.ACCEPT), BookStores.acceptText(AcceptRecord.acceptRecord(id, 7, B)).unwrap());
        if (withGrant) {
            Files.writeString(dir.resolve(BookPaths.GRANT), "{\"epoch\":1,\"answer_seq\":3,\"b\":" + B + "}");
        }
    }

    private static PollLoop loop(Path root, PollReply reply) {
        var calls = new EntryFixtures.Calls();
        return PollLoop.pollLoop(EntryFixtures.source(calls),
                                 EntryFixtures.answering(calls, reply),
                                 new WritingBook(calls, FileTicketWrites.fileTicketWrites(root)),
                                 EntryFixtures.extras(calls),
                                 new EntryFixtures.MemoryEpochs(calls, 4),
                                 FaultHook.none());
    }

    private static JobBook bookOf(Path root) {
        return JobBook.jobBook(BookStores.jsonStore(new Dir(root, List.of(ID, OTHER)))).unwrap();
    }

    private static PollReply revoking(TicketId id) {
        return new PollReply.Answered(EntryFixtures.answer(Option.none(), List.of(), List.of(), List.of(id)));
    }

    @Test
    void aRevokedJobIsNotInTheBookAfterTheRestart_andTheOtherIsStillThere(@TempDir Path root) throws IOException {
        ticket(root, ID, false);
        ticket(root, OTHER, false);
        assertThat(bookOf(root).sum()).as("control: both accepted").isEqualTo(2 * B);

        assertThat(loop(root, revoking(ID)).pollOnce().isSuccess()).isTrue();
        // the restart: a second loop over the same directories, re-reading the book from disk
        assertThat(loop(root, revoking(ID)).pollOnce().isSuccess()).as("a revoke stated again is a success").isTrue();

        var restarted = bookOf(root);
        assertThat(restarted.find(ID).isEmpty()).as("revoked ticket in the book").isTrue();
        assertThat(restarted.find(OTHER).isPresent()).as("other ticket in the book").isTrue();
        assertThat(restarted.sum()).as("book sum").isEqualTo(B);
    }

    @Test
    void theDeleteTouchesOnlyAcceptJson_theGrantStaysUntilTheUnitIsStopped(@TempDir Path root) throws IOException {
        ticket(root, ID, true);

        assertThat(loop(root, revoking(ID)).pollOnce().isSuccess()).isTrue();

        assertThat(Files.exists(root.resolve(ID.value()).resolve(BookPaths.ACCEPT))).as("accept.json").isFalse();
        assertThat(Files.exists(root.resolve(ID.value()).resolve(BookPaths.GRANT))).as("grant.json").isTrue();
    }

    @Test
    void aDeleteThatCannotHappenFailsThePoll_neverAQuietSuccess(@TempDir Path root) throws IOException {
        // a non-empty directory where the file should be: it cannot be deleted
        Files.createDirectories(root.resolve(ID.value()).resolve(BookPaths.ACCEPT).resolve("inside"));

        assertThat(loop(root, revoking(ID)).pollOnce().isFailure()).isTrue();
    }

    @Test
    void aTicketThatIsNotThereIsAlreadyRevoked(@TempDir Path root) {
        assertThat(loop(root, revoking(ID)).pollOnce().isSuccess()).isTrue();
    }
}
