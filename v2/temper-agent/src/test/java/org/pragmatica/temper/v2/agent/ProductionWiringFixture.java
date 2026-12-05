package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.time.Duration;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.Unknowns;
import org.pragmatica.temper.v2.agent.adapter.RecordEncoding;
import org.pragmatica.temper.v2.agent.adapter.HostPollSource;
import org.pragmatica.temper.v2.agent.adapter.DiskTicketBytes;
import org.pragmatica.temper.v2.agent.adapter.DiskRecordWriter;
import org.pragmatica.temper.v2.agent.adapter.DiskTicketCreation;
import org.pragmatica.temper.v2.agent.adapter.DiskTickets;
import org.pragmatica.temper.v2.agent.adapter.EpochDiscard;
import org.pragmatica.temper.v2.agent.adapter.FileTicketWrites;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.HostBook;
import org.pragmatica.temper.v2.agent.adapter.HostClock;
import org.pragmatica.temper.v2.agent.adapter.HostDirectories;
import org.pragmatica.temper.v2.agent.adapter.HostExtras;
import org.pragmatica.temper.v2.agent.adapter.JobBookWriter;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.agent.adapter.RunWindow;
import org.pragmatica.temper.v2.agent.adapter.TermsProgram;
import org.pragmatica.temper.v2.agent.adapter.UnitIdentityFile;
import org.pragmatica.temper.v2.agent.adapter.WindowAdapters;
import org.pragmatica.temper.v2.agent.adapter.WriteRoots;
import org.pragmatica.temper.v2.agent.book.Retirement;
import org.pragmatica.temper.v2.agent.book.Revocation;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.unit.IdentityStop;
import org.pragmatica.temper.v2.agent.unit.JobStart;
import org.pragmatica.temper.v2.agent.unit.SealSweep;
import org.pragmatica.temper.v2.agent.unit.Sealer;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.unit.UnitStarter;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.GrantRecord;
import org.pragmatica.temper.v2.agent.book.TicketBytes;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.book.UnitIdentity;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.window.WindowSample;
import org.pragmatica.temper.v2.agent.entry.AnswerExtras;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;

/// The production wiring of `AgentMain.loop` with one seam swapped, the unit stop: it is a recording stop, so a test sees which units the
/// wiring stopped without a host manager behind them (the production stop is `IdentityStop`). This fixture builds the book and the extras the
/// way `AgentMain.loop` does, from the same public parts (S-START-a moved the assembly seam here: `AgentMain` keeps no seam for a test);
/// the poll source and the transport are the fixtures' (what the controller says is the test's input, not the wiring under test).
final class ProductionWiringFixture {
    static final long B = 1L << 30;

    /// Every unit the production wiring stopped, and what the stop is scripted to answer.
    static final class Stop implements UnitStop {
        final List<TicketId> stopped = new ArrayList<>();
        Result<Unit> answer = success(unit());

        @Override
        public Result<Unit> stop(TicketId id) {
            stopped.add(id);
            return answer;
        }
    }

    private final Path dir;
    final Stop stop = new Stop();
    private final HostBook book;
    private final TicketStore store;
    private final Unknowns unknowns;
    private final TicketBytes bytes;
    private final AnswerExtras extras;

    ProductionWiringFixture(Path dir) {
        this(dir, HostAdapters.boundedRunner(Duration.ofSeconds(30)), Path.of("/"));
    }

    /// The same wiring with the command seam and the root of the window's host reads given: the tickets stay on the real disk under `dir`.
    ProductionWiringFixture(Path dir, CommandRunner runner, Path windowHost) {
        this.dir = dir;
        var host = Path.of("/");
        var argv = UnitArgv.unitArgv("1001", "/home/temper/.temper/agent/job.sh").unwrap();
        var files = HostAdapters.rootedFiles(host);
        var ticketsDir = dir.resolve("tickets");
        var ticketFiles = DiskTickets.diskTickets(HostDirectories.rootedDirectories(host), files, ticketsDir.toString());
        var tickets = BookStores.jsonStore(ticketFiles);

        this.store = tickets;
        this.unknowns = Unknowns.unknowns();
        this.bytes = DiskTicketBytes.diskTicketBytes(ticketFiles, files, host, ticketsDir.toString());
        var identities = UnitIdentityFile.unitIdentityFile(ticketsDir);
        var revocation = Revocation.revocation(tickets, stop, FileTicketWrites.fileTicketWrites(ticketsDir));
        var sealer = Sealer.sealer(runner,
                                   argv.manager(),
                                   RunWindow.runWindow(ticketFiles, WindowAdapters.reader(windowHost, runner, HostClock.system())),
                                   tickets,
                                   RecordEncoding.jsonCodec(),
                                   DiskRecordWriter.diskRecordWriter(ticketsDir),
                                   stop);
        var sweep = SealSweep.sealSweep(tickets, identities, runner, argv.manager(), sealer, "cloudbb-9", HostPollSource.AGENT_VERSION, HostClock.system());
        var writer = JobBookWriter.jobBookWriter(tickets,
                                                 DiskTicketCreation.diskTicketCreation(ticketsDir),
                                                 RunWindow.runWindow(ticketFiles, WindowAdapters.reader(windowHost, runner, HostClock.system())),
                                                 JobStart.jobStart(tickets, identities, UnitStarter.unitStarter(runner, argv.manager(), argv, identities, stop)),
                                                 EpochDiscard.epochDiscard(tickets, ticketFiles, revocation),
                                                 revocation,
                                                 Retirement.retirement(tickets, revocation),
                                                 sweep);

        this.book = HostBook.hostBook(files,
                                      tickets,
                                      Cgroups.AGENT,
                                      HostAdapters.fileStoreDisk(),
                                      TermsProgram.installed(dir.toString(), WriteRoots.roots(dir.toString())),
                                      writer,
                                      Refusals.refusals(),
                                      unknowns);
        this.extras = HostExtras.hostExtras(revocation);
    }

    Path ticket(TicketId id) {
        return dir.resolve("tickets").resolve(id.value());
    }

    void accepted(TicketId id) throws IOException {
        Files.createDirectories(ticket(id));
        Files.writeString(ticket(id).resolve(BookPaths.ACCEPT), BookStores.acceptText(AcceptRecord.acceptRecord(id, 7, B)).unwrap());
    }

    void running(TicketId id) throws IOException {
        accepted(id);
        Files.writeString(ticket(id).resolve(BookPaths.GRANT), "{\"epoch\":1,\"answer_seq\":3,\"b\":" + B + "}");
    }

    /// A started ticket: `accept.json`, a `grant.json` holding the window baseline, and the identity of its unit (`unit.json`).
    void started(TicketId id, WindowSample baseline) throws IOException {
        accepted(id);
        Files.writeString(ticket(id).resolve(BookPaths.GRANT),
                          BookStores.grantText(GrantRecord.grantRecord(4, 3, B, baseline)).unwrap());
        UnitIdentityFile.unitIdentityFile(dir.resolve("tickets"))
                        .record(id, UnitIdentity.unitIdentity("temper-job-" + id.value(), "/run/user/1001/systemd/transient/u.service", "inv-1").unwrap())
                        .unwrap();
    }

    boolean has(TicketId id, String file) {
        return Files.exists(ticket(id).resolve(file));
    }

    /// The loop over the production wiring with the recording stop.
    PollLoop loopReplying(PollReply reply) {
        return over(reply);
    }

    /// The loop over the production wiring that answers `first`, then `next`, one per poll.
    PollLoop loopReplying(PollReply first, PollReply next) {
        var replies = new ArrayDeque<>(List.of(first, next));
        var calls = new EntryFixtures.Calls();

        return PollLoop.pollLoop(EntryFixtures.source(calls),
                                 body -> success(replies.remove()),
                                 book,
                                 extras,
                                 new EntryFixtures.MemoryEpochs(calls, 4),
                                 FaultHook.none());
    }

    /// The loop over the production wiring AND the production poll source (over `host`, a fake host the test serves): every poll body it
    /// sends is appended to `sent`, and the transport answers `first`, then `next`.
    PollLoop loopSending(FakeHost host, List<PollBody> sent, PollReply first, PollReply next) {
        var replies = new ArrayDeque<>(List.of(first, next));
        var calls = new EntryFixtures.Calls();

        return PollLoop.pollLoop(WiredFixture.source(host, store, bytes, Refusals.refusals(), unknowns),
                                 body -> sent(sent, body, replies),
                                 book,
                                 extras,
                                 new EntryFixtures.MemoryEpochs(calls, 4),
                                 FaultHook.none());
    }

    private static Result<PollReply> sent(List<PollBody> sent, PollBody body, ArrayDeque<PollReply> replies) {
        sent.add(body);

        return success(replies.remove());
    }

    private PollLoop over(PollReply reply) {
        var calls = new EntryFixtures.Calls();

        return PollLoop.pollLoop(EntryFixtures.source(calls),
                                 EntryFixtures.answering(calls, reply),
                                 book,
                                 extras,
                                 new EntryFixtures.MemoryEpochs(calls, 4),
                                 FaultHook.none());
    }

    /// An answer whose only statement is `running[]`.
    static PollReply running(List<TicketId> ids) {
        return new PollReply.Answered(EntryFixtures.answer(Option.none(), List.of(), ids, List.of()));
    }

    static PollReply revoking(TicketId id) {
        return new PollReply.Answered(EntryFixtures.answer(Option.none(), List.of(), List.of(), List.of(id)));
    }

    /// An answer whose only statement is `cancels[]`.
    static PollReply cancelling(TicketId id) {
        return stating(List.of(id), List.of(), Option.none(), Option.none(), List.of());
    }

    /// An answer that states only the extras the poll does not carry out yet (`acks[]`, `H_ctl_override`, `desired_agent`, `alarms`),
    /// or `cancels[]` (a revoke).
    static PollReply stating(List<TicketId> cancels,
                             List<TicketId> acks,
                             Option<Long> hCtlOverride,
                             Option<AnswerBody.DesiredAgent> desiredAgent,
                             List<String> alarms) {
        return new PollReply.Answered(new AnswerBody(9, Option.none(), List.of(), List.of(), List.of(), cancels, acks, hCtlOverride, desiredAgent, alarms));
    }

    /// An answer that carries the epoch `epoch` and states nothing else: the agent that owns none adopts it.
    static PollReply adopting(long epoch) {
        return new PollReply.Answered(EntryFixtures.answer(Option.some(epoch), List.of(), List.of(), List.of()));
    }

    static PollReply retired() {
        return PollReply.retired();
    }
}
