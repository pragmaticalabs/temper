package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.DiskArchiveStore;
import org.pragmatica.temper.v2.agent.adapter.DiskTicketCreation;
import org.pragmatica.temper.v2.agent.adapter.DiskTickets;
import org.pragmatica.temper.v2.agent.adapter.ProbeFile;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.unit.DockerProbe;
import org.pragmatica.temper.v2.agent.unit.PinnedImage;
import org.pragmatica.temper.v2.agent.adapter.EpochDiscard;
import org.pragmatica.temper.v2.agent.adapter.FileTicketWrites;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.HostDirectories;
import org.pragmatica.temper.v2.agent.adapter.JobBookWriter;
import org.pragmatica.temper.v2.agent.adapter.DiskRecordWriter;
import org.pragmatica.temper.v2.agent.adapter.ExitFactsFile;
import org.pragmatica.temper.v2.agent.adapter.RecordEncoding;
import org.pragmatica.temper.v2.agent.unit.SealSweep;
import org.pragmatica.temper.v2.agent.unit.Sealer;
import java.time.Clock;
import org.pragmatica.temper.v2.agent.adapter.RunWindow;
import org.pragmatica.temper.v2.agent.adapter.UnitIdentityFile;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.Retirement;
import org.pragmatica.temper.v2.agent.book.Revocation;
import org.pragmatica.temper.v2.agent.unit.IdentityStop;
import org.pragmatica.temper.v2.agent.unit.JobStart;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.agent.unit.UnitSettle;
import org.pragmatica.temper.v2.agent.unit.UnitStarter;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Unit.unit;
import static org.assertj.core.api.Assertions.assertThat;

/// S-START: the production job book's writes, over the real disk adapters (the ticket files are real files in a temp directory; the
/// host's commands and the window's reads are fakes). `accept.json` carries the offer's spec and is created once, `grant.json` is the
/// grant with the baseline read at the first grant and kept by every later one, the unit starts once with the budget and spec of the
/// accept, and a discard of older epochs revokes only the tickets that run under one. `running[]` and the offers repeat on every poll,
/// so each write is idempotent: the repeat changes no file and starts no unit.
class JobBookWriterStartsTheJobTest {
    private static final TicketId ID = StopFixture.TICKET;
    private static final long B = 2 * UnitFixture.GIB;
    private static final String ENTERED = "Thu 2026-12-03 09:00:00 UTC";

    /// The writer over a temp directory, with its recording stop and command host.
    private record Book(Path dir, JobBookWriter writer, StopFixture host, ProductionWiringFixture.Stop stop) {
        static Book under(Path root) {
            var tickets = root.resolve("tickets");
            var base = Path.of("/");
            var files = DiskTickets.diskTickets(HostDirectories.rootedDirectories(base), HostAdapters.rootedFiles(base), tickets.toString());
            var store = BookStores.jsonStore(files);
            var identities = UnitIdentityFile.unitIdentityFile(tickets);
            var host = new StopFixture();
            var stop = new ProductionWiringFixture.Stop();
            var revocation = Revocation.revocation(store, stop, FileTicketWrites.fileTicketWrites(tickets), id -> unit());
            var argv = UnitArgv.unitArgv(UnitFixture.UID, UnitFixture.SCRIPT).unwrap();
            var starter = UnitStarter.unitStarter(host, StopFixture.MANAGER, argv, identities, IdentityStop.identityStop(host, StopFixture.MANAGER, identities), BookFixture.AGENT_CG);
            var window = WindowFixture.under(root).vmstat(10).root("user.slice", 4, 0).root("temper.slice", 1, 1).queueLocal(2)
                                      .docker(3, ENTERED, WindowFixture.DOCKER_GROUP, 5).own("temper.slice/temper-job-1.service", 0, 0).reader();
            var writer = JobBookWriter.jobBookWriter(store,
                                                     DiskTicketCreation.diskTicketCreation(tickets),
                                                     RunWindow.runWindow(files, window, BookFixture.AGENT_CG, "no-copy-of-the-unit"),
                                                     JobStart.jobStart(store, identities, starter, new ReadyPreparations(), DockerProbe.dockerProbe(command -> Result.success(CommandOutput.commandOutput(0, "")), StopFixture.MANAGER.uid(), List.of(), PinnedImage.POSTGRES, ProbeFile.probeFile(tickets), alarm -> {})),
                                                     EpochDiscard.epochDiscard(store, files, revocation),
                                                     revocation,
                                                     Retirement.retirement(store, revocation),
                                                     SealSweep.sealSweep(store,
                                                                         identities,
                                                                         host,
                                                                         StopFixture.MANAGER,
                                                                         Sealer.sealer(host,
                                                                                       StopFixture.MANAGER,
                                                                                       RunWindow.runWindow(files, window, BookFixture.AGENT_CG, "no-copy-of-the-unit"),
                                                                                       store,
                                                                                       RecordEncoding.jsonCodec(),
                                                                                       DiskRecordWriter.diskRecordWriter(tickets),
                                                                                       stop,
                                                                                       UnitSettle.unitSettle(stop, Clock.systemUTC()),
                                                                                       (id, spec) -> Result.success(SealFixture.FINDINGS),
                                                                                       DiskArchiveStore.diskArchiveStore(tickets, tickets.resolveSibling("no-ws"), tickets.resolveSibling("no-out")),
                                                                                       identities,
                                                                                       ExitFactsFile.exitFactsFile(tickets)),
                                                                         "cloudbb-9",
                                                                         "v2-test",
                                                                         Clock.systemUTC(),
                                                                         new ReadyPreparations(),
                                                                         alarm -> {}));

            return new Book(tickets, writer, host, stop);
        }

        Path file(String id, String name) {
            return dir.resolve(id).resolve(name);
        }

        boolean has(String id, String name) {
            return Files.exists(file(id, name));
        }

        String text(String id, String name) throws IOException {
            return Files.readString(file(id, name));
        }

        /// A ticket that runs: its `accept.json` and a `grant.json` of `epoch`.
        void running(String id, long epoch) throws IOException {
            Files.createDirectories(dir.resolve(id));
            Files.writeString(file(id, BookPaths.ACCEPT), BookStores.acceptText(AcceptRecord.acceptRecord(TicketId.fromWire(id), 1, B)).unwrap());
            Files.writeString(file(id, BookPaths.GRANT), "{\"epoch\":" + epoch + ",\"answer_seq\":3,\"b\":" + B + "}");
        }

        void acceptedOnly(String id) throws IOException {
            Files.createDirectories(dir.resolve(id));
            Files.writeString(file(id, BookPaths.ACCEPT), BookStores.acceptText(AcceptRecord.acceptRecord(TicketId.fromWire(id), 1, B)).unwrap());
        }
    }

    private static AcceptRecord offered(long b) {
        var offer = UnitFixture.offer("build", b);

        return AcceptRecord.acceptRecord(offer.id(), offer.seq(), b).withSpec(offer.spec());
    }

    @Test
    void accept_createsAcceptJsonWithTheOffersSpec_thatTheBookReadsBack(@TempDir Path root) throws IOException {
        var book = Book.under(root);
        var accept = offered(B);

        assertThat(book.writer().accept(accept).isSuccess()).isTrue();

        var read = BookStores.acceptRecord(book.text(ID.value(), BookPaths.ACCEPT)).unwrap();

        assertThat(read).isEqualTo(accept);
        assertThat(read.spec().isPresent()).as("the spec").isTrue();
    }

    @Test
    void anAcceptRepeatedOnTheNextPoll_keepsTheFirstFile(@TempDir Path root) throws IOException {
        var book = Book.under(root);
        book.writer().accept(offered(B)).unwrap();
        var first = book.text(ID.value(), BookPaths.ACCEPT);

        var again = book.writer().accept(offered(B / 2));

        assertThat(again.isSuccess()).isTrue();
        assertThat(book.text(ID.value(), BookPaths.ACCEPT)).isEqualTo(first);
    }

    @Test
    void anAcceptJsonOfBeforeTheStartWasWired_readsWithNoSpec() {
        var text = "{\"id\":\"t00000000001\",\"seq\":1,\"b\":" + B + "}";

        assertThat(BookStores.acceptRecord(text).unwrap().spec()).isEqualTo(Option.none());
    }

    @Test
    void grantOfAnAcceptedJob_writesGrantJsonOnce_andTheRepeatKeepsItsBaseline(@TempDir Path root) throws IOException {
        var book = Book.under(root);
        book.writer().accept(offered(B)).unwrap();

        var granted = book.writer().grant(ID, 4, 9).unwrap();
        var first = book.text(ID.value(), BookPaths.GRANT);
        var again = book.writer().grant(ID, 5, 11).unwrap();

        assertThat(granted).isEqualTo(Option.some(ID));
        assertThat(again).isEqualTo(Option.some(ID));
        assertThat(BookStores.grantRecord(first).unwrap().epoch()).isEqualTo(4);
        assertThat(book.text(ID.value(), BookPaths.GRANT)).as("the repeat is the same grant").isEqualTo(first);
    }

    @Test
    void grantOfAnIdWithNoAccept_isNoneAndWritesNothing(@TempDir Path root) {
        var book = Book.under(root);

        assertThat(book.writer().grant(ID, 1, 3).unwrap()).isEqualTo(Option.none());
        assertThat(book.has(ID.value(), BookPaths.GRANT)).isFalse();
    }

    @Test
    void start_runsTheUnitOnceWithTheBudgetAndSpecOfTheAccept(@TempDir Path root) throws IOException {
        var book = Book.under(root);
        book.writer().accept(offered(B)).unwrap();

        assertThat(book.writer().start(ID).isSuccess()).isTrue();
        assertThat(book.writer().start(ID).isSuccess()).as("running[] states the id again").isTrue();

        var runs = book.host().commands.stream().filter(command -> command.contains("systemd-run")).toList();

        assertThat(runs).hasSize(1);
        assertThat(runs.get(0)).contains("MemoryMax=2G", "TEMPER_TICKET=t00000000001");
        assertThat(book.has(ID.value(), BookPaths.UNIT)).as("unit.json").isTrue();
    }

    @Test
    void start_ofAnAcceptWithNoSpec_failsNamingItAndRunsNothing(@TempDir Path root) throws IOException {
        var book = Book.under(root);
        book.acceptedOnly(ID.value());

        var started = book.writer().start(ID);

        assertThat(UnitFixture.causeOf(started)).isInstanceOf(UnitError.NoSpec.class);
        assertThat(book.host().commands).isEmpty();
    }

    @Test
    void start_ofAnIdWithNoAccept_failsAndRunsNothing(@TempDir Path root) {
        var book = Book.under(root);

        assertThat(UnitFixture.causeOf(book.writer().start(ID))).isInstanceOf(UnitError.NoSpec.class);
        assertThat(book.host().commands).isEmpty();
    }

    @Test
    void discardOlderThan_revokesOnlyTheTicketsThatRunUnderAnOlderEpoch(@TempDir Path root) throws IOException {
        var book = Book.under(root);
        book.running("t00000000001", 1);
        book.running("t00000000002", 5);
        book.running("t00000000003", 7);
        book.acceptedOnly("t00000000004");

        assertThat(book.writer().discardOlderThan(5).isSuccess()).isTrue();

        assertThat(book.stop().stopped).containsExactly(TicketId.fromWire("t00000000001"));
        assertThat(book.has("t00000000001", BookPaths.GRANT)).as("older: grant").isFalse();
        assertThat(book.has("t00000000001", BookPaths.ACCEPT)).as("older: accept").isFalse();
        assertThat(book.has("t00000000002", BookPaths.GRANT)).as("same epoch").isTrue();
        assertThat(book.has("t00000000003", BookPaths.GRANT)).as("newer epoch").isTrue();
        assertThat(book.has("t00000000004", BookPaths.ACCEPT)).as("accept only").isTrue();
    }

    @Test
    void discardOlderThan_attemptsEveryRevoke_andFailsWhenOneUnitWillNotStop(@TempDir Path root) throws IOException {
        var book = Book.under(root);
        book.running("t00000000001", 1);
        book.running("t00000000002", 2);
        book.stop().answer = Causes.cause("Failed to stop temper-job-t00000000001.service: Access denied").result();

        var discarded = book.writer().discardOlderThan(5);

        assertThat(discarded.isFailure()).as("the epoch stays unowned, so the next answer adopts it again").isTrue();
        assertThat(book.stop().stopped).as("both attempted").hasSize(2);
        assertThat(book.has("t00000000001", BookPaths.GRANT)).as("a failed stop leaves the job").isTrue();
    }

    @Test
    void discardOlderThan_onAnEmptyBook_succeeds(@TempDir Path root) {
        assertThat(Book.under(root).writer().discardOlderThan(2).isSuccess()).isTrue();
    }
}
