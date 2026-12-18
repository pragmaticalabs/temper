package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.nio.file.Files;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.DiskRecordWriter;
import org.pragmatica.temper.v2.agent.adapter.HostDirectories;
import org.pragmatica.temper.v2.agent.adapter.RecordEncoding;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.RecordBytes;
import org.pragmatica.temper.v2.agent.book.RecordCodec;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.unit.UnitSettle;
import org.pragmatica.temper.v2.agent.book.RecordWriter;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.unit.RecordBuilder;
import org.pragmatica.temper.v2.agent.unit.SealJob;
import org.pragmatica.temper.v2.agent.unit.Sealer;
import org.pragmatica.temper.v2.agent.unit.UnitManager;
import org.pragmatica.temper.v2.agent.window.JobMemory;
import org.pragmatica.temper.v2.agent.window.SealWindow;
import org.pragmatica.temper.v2.agent.window.Window;
import org.pragmatica.temper.v2.agent.window.WindowReader;
import org.pragmatica.temper.v2.agent.window.WindowSample;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Unit.unit;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.temper.v2.agent.adapter.DiskArchiveStore;
import org.pragmatica.temper.v2.agent.unit.ArchiveStore;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.agent.unit.FindingsSource;
import org.pragmatica.temper.v2.agent.unit.RecordFindings;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Counts.PluginCount;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.lang.utils.Causes;
import java.util.Set;

/// One ended unit on a fake host, and a `Sealer` over it whose every seam writes into ONE ordered log: the unit's `show`, the
/// window's reads, the record write and the stop. The in-memory ticket directory sees what the fake writer writes, so the
/// sealed marker is what the writer made, not a flag.
final class SealFixture {
    static final TicketId TICKET = TicketId.fromWire("t00000000001");
    static final String JOB = "temper.slice/temper-job-t00000000001.service";
    static final UnitManager MANAGER = new UnitManager("1001");
    static final UtcInstant SUBMITTED = UtcInstant.fromWire("2026-12-04T20:40:00Z");
    /// Distinct, non-zero figures: a record that carries a default zero instead of these is visible.
    static final RecordFindings FINDINGS = RecordFindings.recordFindings(Counts.counts(PluginCount.pluginCount(40, 2), PluginCount.pluginCount(12, 1)),
                                                                         ManifestResult.manifestResult(Set.of("ATest", "BTest"), Set.of("ATest", "CTest")),
                                                                         Summary.summary(List.of("ATest#first", "BTest#second"), "boom\nat Foo.bar\n"));

    final List<String> events = new ArrayList<>();
    final FakeTickets tickets = FakeTickets.empty().bare("t00000000001");
    final List<RecordBytes> written = new ArrayList<>();
    private final WindowFixture host;
    private final Path root;
    private Path archives;
    private String show;
    private RecordCodec codec = RecordEncoding.jsonCodec();
    private TicketFiles files = tickets;
    private RecordWriter writer = new Fake();
    private Option<Result<Unit>> writeFails = Option.none();
    private Option<Result<Unit>> stopFails = Option.none();
    private Option<Result<Unit>> settleFails = Option.none();
    private UnitStop stopper = this::stop;
    /// The identity recorded at start (`unit.json`), the one `UnitShowFixture` units carry.
    final StopFixture.Identities identities = new StopFixture.Identities().holding(StopFixture.STARTED);
    /// The exit facts written before the seal's stop (`exit-facts.json`), in memory; its writes and reads are in `events`.
    final FakeExitFacts exitFacts = new FakeExitFacts(events);
    private Clock settleClock = Clock.fixed(WindowFixture.START, ZoneOffset.UTC);
    private WindowSample baseline;
    private JobMemory memory = JobMemory.absent();
    private FindingsSource findings = (id, spec) -> Result.success(FINDINGS);

    private SealFixture(Path root, WindowFixture host, String show) {
        this.root = root;
        this.archives = root;
        this.host = host;
        this.show = show;
    }

    /// A quiet host and a unit the text describes.
    static SealFixture of(Path root, String show) {
        return new SealFixture(root,
                               WindowFixture.under(root)
                                            .vmstat(10)
                                            .root("user.slice", 4, 0)
                                            .root("temper.slice", 1, 1)
                                            .queueLocal(2)
                                            .docker(3, "Thu 2026-12-03 09:00:00 UTC", WindowFixture.DOCKER_GROUP, 5)
                                            .own(JOB, 0, 0),
                               show);
    }

    /// The seal's clock for the unit's end state (`UnitSettle`): the instant the hang guard is counted at. The default is before the unit's main exit, so a unit still stopping is waited for.
    SealFixture settlingAt(java.time.Instant now) {
        settleClock = Clock.fixed(now, ZoneOffset.UTC);
        return this;
    }

    SealFixture findings(FindingsSource value) {
        findings = value;
        return this;
    }

    SealFixture codec(RecordCodec value) {
        codec = value;
        return this;
    }

    /// The record goes to a real disk and is read back from it: `dir/<id>/record.json`.
    SealFixture onDisk(Path dir) {
        archives = dir;
        files = new DiskTickets(dir);
        writer = DiskRecordWriter.diskRecordWriter(dir);
        return this;
    }

    /// The log tail the unit left, as the seal finds it (`log-tail.txt` beside the ticket's record).
    SealFixture log(byte[] bytes) {
        return part(UploadPaths.LOG_TAIL, bytes);
    }

    /// The test reports the unit left, as the seal finds them (`reports.xml`).
    SealFixture reports(byte[] bytes) {
        return part(UploadPaths.REPORTS, bytes);
    }

    /// The tickets directory the archive is read from and kept in.
    SealFixture archivesAt(Path dir) {
        archives = dir;
        return this;
    }

    /// The archive the seal kept (`archive.tar` beside the ticket's record).
    byte[] keptArchive() {
        return unchecked(() -> Files.readAllBytes(archives.resolve(TICKET.value()).resolve(UploadPaths.ARCHIVE)));
    }

    private SealFixture part(String name, byte[] bytes) {
        unchecked(() -> Files.write(ticketDir().resolve(name), bytes));
        return this;
    }

    private Path ticketDir() {
        return unchecked(() -> Files.createDirectories(archives.resolve(TICKET.value())));
    }

    private static <T> T unchecked(ThrowingFn0<T> read) {
        return Result.lift(Causes::fromThrowable, read).unwrap();
    }

    /// The record goes to a real disk through the given channel opener, so a test fails a force of the real writer.
    SealFixture onDisk(Path dir, DiskRecordWriter.Opener opener) {
        archives = dir;
        files = new DiskTickets(dir);
        writer = DiskRecordWriter.diskRecordWriter(dir, opener);
        return this;
    }

    /// The unit never ran, so the run's own cgroup was never made.
    SealFixture ownGone() {
        host.ownGone(JOB);
        return this;
    }

    /// The record writes again (the seal that died after its stop is retried).
    SealFixture writeSucceeds() {
        writeFails = Option.none();
        return this;
    }

    SealFixture writeFails(Result<Unit> failure) {
        writeFails = Option.some(failure);
        return this;
    }

    /// The stop is this one, not the logging fake.
    SealFixture stopWith(UnitStop value) {
        stopper = value;
        return this;
    }

    /// The seal's own stop of a parked unit (`UnitSettle`) fails with `failure`.
    SealFixture settleStopFails(Result<Unit> failure) {
        settleFails = Option.some(failure);
        return this;
    }

    /// The unit the host shows from now on is this `show` text (the seal's stop collected it, or another invocation took its name).
    SealFixture showing(String text) {
        show = text;
        return this;
    }

    SealFixture stopFails(Result<Unit> failure) {
        stopFails = Option.some(failure);
        return this;
    }

    /// The run's own cgroup raised `oom` in the window (row 6: `own`).
    SealFixture ownKilled() {
        host.own(JOB, 1, 0);
        return this;
    }

    SealFixture alreadySealed(String text) {
        tickets.file("t00000000001", BookPaths.SEALED, text).file("t00000000001", BookPaths.DURABLE, "");
        return this;
    }

    WindowReader windows() {
        return WindowReader.windowReader(host.files(),
                                         HostDirectories.rootedDirectories(root),
                                         this::run,
                                         Clock.fixed(WindowFixture.START, ZoneOffset.UTC));
    }

    /// The baseline is read BEFORE the unit ends, so its reads are taken out of the log: the log starts at the seal.
    SealJob job(boolean cancelRequested) {
        return job(cancelRequested, Option.none());
    }

    /// The same job of a ticket that ran this spec: the record carries it, and the seal reads from it whether findings are expected.
    SealJob job(boolean cancelRequested, Option<Spec> spec) {
        baseline = windows().baseline().unwrap();
        events.clear();
        return SealJob.sealJob(RecordBuilder.recordBuilder(TICKET, "cloudbb-9", 7, "v2-test", SUBMITTED, spec, cancelRequested),
                               false);
    }

    /// The end read of the window over the baseline `job` took before the unit ended.
    private SealWindow window() {
        return new SealWindow() {
            @Override
            public Result<Window> atSeal(TicketId id, boolean isolated, Exit exit) {
                return windows().close(baseline, host.ownOf(List.of(JOB)), exit);
            }

            @Override
            public JobMemory memoryAtSeal(TicketId id) {
                return memory;
            }
        };
    }

    /// The job cgroup's end readings the unit's copies give (#470); the default reads nothing.
    SealFixture memory(JobMemory value) {
        memory = value;
        return this;
    }

    /// The command seam of the host: the unit's `show`, the window's reads.
    RendersEnvironment runner() {
        return this::run;
    }

    /// The fake host the window reads, for a test that changes it between the grant and the seal.
    WindowFixture windowHost() {
        return host;
    }

    /// The root the window's host reads are served from.
    Path root() {
        return root;
    }

    /// A sealer whose host knows the unit only under the user manager of `uid`: a `show` addressed to any other manager (the bare
    /// `systemctl --user` of the agent's own) does not find it and fails.
    Sealer sealerOnlyUnder(String uid) {
        return sealerOver(argv -> underManager(uid, argv));
    }

    private Sealer sealerOver(RendersEnvironment commands) {
        return sealerOver(commands, store -> store);
    }

    /// A sealer whose archive store is the production disk store as `wrap` decorates it (a test that fails the archive, or guards it as `AgentMain` does).
    Sealer sealerArchiving(Fn1<ArchiveStore, ArchiveStore> wrap) {
        return sealerOver(this::run, wrap);
    }

    private Sealer sealerOver(RendersEnvironment commands, Fn1<ArchiveStore, ArchiveStore> wrap) {
        return Sealer.sealer(commands, MANAGER, window(), BookStores.jsonStore(files), codec, writer, stopper, UnitSettle.unitSettle(this::settleStop, settleClock), findings, wrap.apply(DiskArchiveStore.diskArchiveStore(archives, archives.resolveSibling("no-ws"), archives.resolveSibling("no-out"))), identities, exitFacts);
    }

    private Result<CommandOutput> underManager(String uid, List<String> argv) {
        return argv.contains("temper-job-t00000000001") && !argv.contains("XDG_RUNTIME_DIR=/run/user/" + uid)
               ? HostError.NotRun.notRun(String.join(" ", argv), "the unit is not under this manager").result()
               : run(argv);
    }

    Sealer sealer() {
        return sealerOver(this::run);
    }

    private Result<CommandOutput> run(List<String> argv) {
        events.add(label(argv));
        return argv.contains("temper-job-t00000000001")
               ? Result.success(CommandOutput.commandOutput(0, show))
               : host.runner().run(argv);
    }

    private static String label(List<String> argv) {
        return argv.contains("temper-job-t00000000001")
               ? "show-unit"
               : argv.getFirst().equals("journalctl")
                 ? "journal"
                 : "docker-unit";
    }

    /// The in-memory writer: the record and its durable marker, as `DiskRecordWriter` leaves them after a good write.
    private final class Fake implements RecordWriter {
        @Override
        public Result<Unit> write(TicketId id, RecordBytes bytes) {
            events.add("write");
            written.add(bytes);
            return writeFails.or(() -> Result.success(placed(id, bytes)));
        }

        @Override
        public Result<String> confirm(TicketId id) {
            events.add("confirm");
            tickets.file(id.value(), BookPaths.DURABLE, "");
            return Result.success("confirmed");
        }

        private Unit placed(TicketId id, RecordBytes bytes) {
            tickets.file(id.value(), BookPaths.SEALED, new String(bytes.bytes(), StandardCharsets.UTF_8))
                   .file(id.value(), BookPaths.DURABLE, "");
            return unit();
        }
    }

    /// The seal's own stop of a unit parked in `active`/`exited` (C-398, `UnitSettle`): logged apart from the release's `stop`, so the order "settle, window, record, release" can be told.
    private Result<Unit> settleStop(TicketId id) {
        events.add("settle-stop");
        return settleFails.or(() -> Result.success(unit()));
    }

    private Result<Unit> stop(TicketId id) {
        events.add("stop");
        return stopFails.or(() -> Result.success(unit()));
    }
}
