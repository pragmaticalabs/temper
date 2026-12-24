package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.adapter.AgentMain;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.unit.FindingsSource;
import org.pragmatica.temper.v2.agent.unit.Preparations;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.agent.adapter.HostPollSource;
import org.pragmatica.temper.v2.agent.entry.JobBook;
import org.pragmatica.temper.v2.agent.adapter.UnitIdentityFile;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.GrantRecord;
import org.pragmatica.temper.v2.agent.book.UnitIdentity;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.window.ComparisonCgroups.Picked;
import org.pragmatica.temper.v2.agent.window.DockerMark;
import org.pragmatica.temper.v2.agent.window.WindowSample;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;

/// The production wiring, built by `AgentMain.run` itself (C-V234-R1 item 4): the book, the extras, the sweep, the sealer and the stop are the
/// ones `AgentMain` assembles, with three seams filled through `AgentSeams` (the command runner, a recording stop, the alarm sink). Nothing of
/// the wiring is re-assembled here, so a wrong part in `AgentMain` is seen by every test that uses this fixture.
final class ProductionWiringFixture {
    static final long B = 1L << 30;
    /// The window baseline production writes into every `grant.json` (`RunWindow.grantText`, the one writer: a baseline that cannot be read fails the grant).
    static final WindowSample BASELINE = WindowSample.windowSample(UtcInstant.fromWire("2026-12-03T09:00:00Z"), 0, Picked.nothing(), 0, DockerMark.dockerMark(0, 0, "Thu 2026-12-03 09:00:00 UTC"), Picked.nothing());

    /// Every unit the production wiring stopped, and what the stop is scripted to answer.
    static final class Stop implements UnitStop {
        final List<TicketId> stopped = new ArrayList<>();
        Result<Unit> answer = success(unit());
        /// Tickets whose stop fails whatever `answer` says.
        final java.util.Set<TicketId> failing = new java.util.HashSet<>();
        /// What the stop does before it answers (C-398: the unit's `ExecStopPost` runs inside `systemctl stop`, so a test lands the copy, and moves its clock, here).
        Runnable during = () -> {};

        @Override
        public Result<Unit> stop(TicketId id) {
            stopped.add(id);
            during.run();
            return failing.contains(id)
                   ? org.pragmatica.lang.utils.Causes.cause("The stop of " + id.value() + " fails").result()
                   : answer;
        }
    }

    private final Path root;
    final Stop stop = new Stop();
    final List<TicketAlarm> alarms = new ArrayList<>();
    private final PollLoop built;

    ProductionWiringFixture(Path dir) {
        this(dir, new FakeCommands(), dir);
    }

    /// The production wiring built through `AgentMain.run` over the host rooted at `windowHost` (its tickets are `<root>/state/tickets`, its window
    /// reads the fake host's files), with three seams filled (`AgentSeams`): the command seam `runner`, the recording stop and the alarm list. The
    /// loop `AgentMain` builds is kept at the `adjust` seam; each `loopReplying` swaps in the fixtures' poll source, transport and epoch (what the
    /// controller says is the test's input, not the wiring under test) and keeps the book and the extras `AgentMain` built.
    ProductionWiringFixture(Path dir, CommandRunner runner, Path windowHost) {
        this(dir, runner, windowHost, (id, spec) -> Result.success(SealFixture.FINDINGS));
    }

    /// The same wiring with the findings seam the test gives.
    ProductionWiringFixture(Path dir, CommandRunner runner, Path windowHost, FindingsSource findings) {
        this(dir, runner, windowHost, Option.some(findings), (String) null);
    }

    /// The same wiring with the findings seam of `AgentSeams.production()` (`none`: `AgentMain` makes the one that reads the workspaces' reports).
    ProductionWiringFixture(Path dir, CommandRunner runner, Path windowHost, Option<FindingsSource> findings) {
        this(dir, runner, windowHost, findings, (String) null);
    }

    /// The same wiring whose controller is at `controller` (a loopback address: the source fetch and the record `PUT` of the production wiring go there).
    ProductionWiringFixture(Path dir, CommandRunner runner, Path windowHost, String controller) {
        this(dir, runner, windowHost, Option.some((FindingsSource) (id, spec) -> Result.success(SealFixture.FINDINGS)), controller);
    }

    /// The same wiring with the findings seam the test gives (`none`: the production one) whose seal waits for the unit's snapshot of its own counters by `clock` (I-W1: a test moves it, the wait is not a sleep).
    ProductionWiringFixture(Path dir, CommandRunner runner, Path windowHost, Option<FindingsSource> findings, Clock clock) {
        this(dir, runner, windowHost, findings, null, AgentSeams.PREPARE_DEADLINE, Option.none(), clock);
    }

    /// The same wiring whose controller is at `controller` and whose prepare of a source is given up after `prepareDeadline`.
    ProductionWiringFixture(Path dir, CommandRunner runner, Path windowHost, String controller, Duration prepareDeadline) {
        this(dir, runner, windowHost, Option.some((FindingsSource) (id, spec) -> Result.success(SealFixture.FINDINGS)), controller, prepareDeadline, Option.none(), Clock.systemUTC());
    }

    ProductionWiringFixture(Path dir, CommandRunner runner, Path windowHost, String controller, UnaryOperator<AgentSeams> shaped) {
        this(dir, runner, windowHost, Option.some((FindingsSource) (id, spec) -> Result.success(SealFixture.FINDINGS)), controller, AgentSeams.PREPARE_DEADLINE, Option.none(), Clock.systemUTC(), shaped);
    }

    private ProductionWiringFixture(Path dir, CommandRunner runner, Path windowHost, Option<FindingsSource> findings, String controller) {
        this(dir, runner, windowHost, findings, controller, AgentSeams.PREPARE_DEADLINE, Option.none(), Clock.systemUTC());
    }

    /// The same wiring whose controller is at `controller` and whose source step is `preparations` (a test's wrapper of the production `JobSources`).
    ProductionWiringFixture(Path dir, CommandRunner runner, Path windowHost, String controller, Preparations preparations) {
        this(dir, runner, windowHost, Option.some((FindingsSource) (id, spec) -> Result.success(SealFixture.FINDINGS)), controller, AgentSeams.PREPARE_DEADLINE, Option.some(preparations), Clock.systemUTC());
    }

    /// The same wiring over seams the test shapes after the fixture filled them (#489: `AgentSeams.production()`'s docker settings, which `agentSeams` leaves off).
    ProductionWiringFixture(Path dir, CommandRunner runner, Path windowHost, Option<FindingsSource> findings, UnaryOperator<AgentSeams> shaped) {
        this(dir, runner, windowHost, findings, null, AgentSeams.PREPARE_DEADLINE, Option.none(), Clock.systemUTC(), shaped);
    }

    private ProductionWiringFixture(Path dir, CommandRunner runner, Path windowHost, Option<FindingsSource> findings, String controller, Duration prepareDeadline,
                                    Option<Preparations> preparations, Clock clock) {
        this(dir, runner, windowHost, findings, controller, prepareDeadline, preparations, clock, UnaryOperator.identity());
    }

    private ProductionWiringFixture(Path dir, CommandRunner runner, Path windowHost, Option<FindingsSource> findings, String controller, Duration prepareDeadline,
                                    Option<Preparations> preparations, Clock clock, UnaryOperator<AgentSeams> shaped) {
        var held = new PollLoop[1];
        var env = new java.util.HashMap<>(Map.of("TEMPER_AGENT_KEY", EntryFixtures.KEY_VALUE, "TEMPER_AGENT_HOST", "cloudbb-9", "TEMPER_AGENT_DIR", STATE,
                                                 "TEMPER_AGENT_UID", "1001", "TEMPER_AGENT_GIT_MAX", "536870912", "TEMPER_AGENT_JOB_SCRIPT", "/home/temper/.temper/agent/job.sh"));

        env.put("TEMPER_AGENT_CONTROLLER_URL", controller == null ? QuietController.url() : controller);

        this.root = MountFixture.clean(windowHost);
        AgentMain.run(env, root, shaped.apply(seamsOver(runner, findings, controller, prepareDeadline, preparations, clock)), duration -> Result.success(unit()), () -> false, loop -> {
            held[0] = loop;
            return loop;
        }).unwrap();
        this.built = held[0];
    }

    /// Every workspace is already made unless the test gives a controller: a test that fills none is about something other than the source of a job, and the
    /// source step (`JobSources`, driven by `SourceIsPreparedAtStartTest`) is the production one only where a controller can serve the bundle.
    private AgentSeams seamsOver(CommandRunner runner, Option<FindingsSource> findings, String controller, Duration prepareDeadline,
                                  Option<Preparations> preparations, Clock clock) {
        return AgentSeams.agentSeams(runner,
                                     runner,
                                     real -> stop,
                                     alarms::add,
                                     findings,
                                     prepareDeadline,
                                     controller == null ? Option.some(new ReadyPreparations()) : preparations,
                                     clock);
    }

    private static final String STATE = "/state";

    private PollLoop production() {
        return built;
    }

    private HostPollSource productionSource() {
        return (HostPollSource) production().source();
    }

    Path ticket(TicketId id) {
        return root.resolve(STATE.substring(1)).resolve("tickets").resolve(id.value());
    }

    void accepted(TicketId id) throws IOException {
        Files.createDirectories(ticket(id));
        Files.writeString(ticket(id).resolve(BookPaths.ACCEPT), BookStores.acceptText(AcceptRecord.acceptRecord(id, 7, B)).unwrap());
    }

    /// An accepted ticket whose accept carries a spec with the run deadline `seconds`, no grant.
    void acceptedWithDeadline(TicketId id, int seconds) throws IOException {
        Files.createDirectories(ticket(id));
        Files.writeString(ticket(id).resolve(BookPaths.ACCEPT),
                          BookStores.acceptText(AcceptRecord.acceptRecord(id, 7, B).withSpec(BookFixture.offer(id.value(), B, false, Option.some(seconds)).spec())).unwrap());
    }

    void running(TicketId id) throws IOException {
        granted(id, BASELINE);
    }

    /// A granted ticket whose accept carries a spec with the run deadline `seconds`: the grant is the baseline's.
    void grantedWithDeadline(TicketId id, WindowSample baseline, int seconds) throws IOException {
        Files.createDirectories(ticket(id));
        Files.writeString(ticket(id).resolve(BookPaths.ACCEPT),
                          BookStores.acceptText(AcceptRecord.acceptRecord(id, 7, B).withSpec(BookFixture.offer(id.value(), B, false, Option.some(seconds)).spec())).unwrap());
        Files.writeString(ticket(id).resolve(BookPaths.GRANT),
                          BookStores.grantText(GrantRecord.grantRecord(4, 3, B, baseline)).unwrap());
    }

    /// A ticket granted now whose accept carries a spec (run deadline one hour) and the sha256 of the source bundle its start prepares from.
    void grantedFrom(TicketId id, String source) throws IOException {
        accepting(id, accept -> accept.withSource(source));
    }

    /// A ticket granted now whose accept carries a spec (run deadline one hour) and names no source bundle: a sha source.
    void grantedFromSha(TicketId id) throws IOException {
        accepting(id, accept -> accept);
    }

    /// The same ticket of a sha source whose spec is a `script` (#550) with `args`: the file's path, then its argv.
    void grantedScript(TicketId id, List<String> args) throws IOException {
        var spec = BookFixture.offer(id.value(), B, false, Option.some(3600)).spec();

        accepting(id,
                  Spec.spec(spec.repo(), spec.sha(), JobKind.SCRIPT, args, List.of(), List.of(), Option.some(2), 1, false, List.of(), false, NetMode.HOST, Option.some(3600), Option.none()).unwrap(),
                  accept -> accept);
    }

    private void accepting(TicketId id, Fn1<AcceptRecord, AcceptRecord> source) throws IOException {
        accepting(id, BookFixture.offer(id.value(), B, false, Option.some(3600)).spec(), source);
    }

    private void accepting(TicketId id, Spec spec, Fn1<AcceptRecord, AcceptRecord> source) throws IOException {
        var now = WindowSample.windowSample(UtcInstant.utcInstant(Instant.now()).unwrap(), BASELINE.vmstat(), BASELINE.roots(), BASELINE.queueOomLocal(), BASELINE.docker(), BASELINE.beside());

        Files.createDirectories(ticket(id));
        Files.writeString(ticket(id).resolve(BookPaths.ACCEPT), BookStores.acceptText(source.apply(AcceptRecord.acceptRecord(id, 7, B).withSpec(spec))).unwrap());
        Files.writeString(ticket(id).resolve(BookPaths.GRANT), BookStores.grantText(GrantRecord.grantRecord(4, 3, B, now)).unwrap());
    }

    /// A granted ticket: `accept.json` and a `grant.json` holding the window baseline, and no unit yet.
    void granted(TicketId id, WindowSample baseline) throws IOException {
        accepted(id);
        Files.writeString(ticket(id).resolve(BookPaths.GRANT),
                          BookStores.grantText(GrantRecord.grantRecord(4, 3, B, baseline)).unwrap());
    }

    /// A started ticket: granted, and the identity of its unit (`unit.json`).
    void started(TicketId id, WindowSample baseline) throws IOException {
        granted(id, baseline);
        UnitIdentityFile.unitIdentityFile(ticket(id).getParent())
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
                                 production().book(),
                                 production().extras(),
                                 new EntryFixtures.MemoryEpochs(calls, 4),
                                 FaultHook.none());
    }

    /// The loop over the production wiring AND the production poll source (over `host`, a fake host the test serves): every poll body it
    /// sends is appended to `sent`, and the transport answers `first`, then `next`.
    PollLoop loopSending(FakeHost host, List<PollBody> sent, PollReply first, PollReply next) {
        var replies = new ArrayDeque<>(List.of(first, next));
        var calls = new EntryFixtures.Calls();

        return PollLoop.pollLoop(WiredFixture.source(host, productionSource().tickets(), productionSource().bytes(), productionSource().refusals(), productionSource().unknowns(), productionSource().failures()),
                                 body -> sent(sent, body, replies),
                                 production().book(),
                                 production().extras(),
                                 new EntryFixtures.MemoryEpochs(calls, 4),
                                 FaultHook.none());
    }

    /// The same, answering the given replies one per poll.
    PollLoop loopSending(FakeHost host, List<PollBody> sent, List<PollReply> given) {
        var replies = new ArrayDeque<>(given);
        var calls = new EntryFixtures.Calls();

        return PollLoop.pollLoop(WiredFixture.source(host, productionSource().tickets(), productionSource().bytes(), productionSource().refusals(), productionSource().unknowns(), productionSource().failures()),
                                 body -> sent(sent, body, replies),
                                 production().book(),
                                 production().extras(),
                                 new EntryFixtures.MemoryEpochs(calls, 4),
                                 FaultHook.none());
    }

    /// The loop over `book` answering `first`, then `next`.
    PollLoop loopOver(JobBook book, PollReply first, PollReply next) {
        var replies = new ArrayDeque<>(List.of(first, next));
        var calls = new EntryFixtures.Calls();

        return PollLoop.pollLoop(EntryFixtures.source(calls), body -> success(replies.remove()), book, production().extras(), new EntryFixtures.MemoryEpochs(calls, 4), FaultHook.none());
    }

    /// The state directory the production wiring uses (`<host root>/state`).
    Path state() {
        return ticket(TicketId.fromWire("t00000000000")).getParent().getParent();
    }

    /// The grant the book writes at `running[]` (its window baseline is the baseline fixture's): the poll under test is about the accept and the start.
    void grant(TicketId id) throws IOException {
        Files.writeString(ticket(id).resolve(BookPaths.GRANT), BookStores.grantText(GrantRecord.grantRecord(4, 3, B, BASELINE)).unwrap());
    }

    private static Result<PollReply> sent(List<PollBody> sent, PollBody body, ArrayDeque<PollReply> replies) {
        sent.add(body);

        return success(replies.remove());
    }

    private PollLoop over(PollReply reply) {
        var calls = new EntryFixtures.Calls();

        return PollLoop.pollLoop(EntryFixtures.source(calls),
                                 EntryFixtures.answering(calls, reply),
                                 production().book(),
                                 production().extras(),
                                 new EntryFixtures.MemoryEpochs(calls, 4),
                                 FaultHook.none());
    }

    /// An answer whose only statement is `running[]`.
    static PollReply running(List<TicketId> ids) {
        return new PollReply.Answered(EntryFixtures.answer(Option.none(), List.of(), ids, List.of()));
    }

    static PollReply revoking(List<TicketId> ids) {
        return new PollReply.Answered(EntryFixtures.answer(Option.none(), List.of(), List.of(), ids));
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
