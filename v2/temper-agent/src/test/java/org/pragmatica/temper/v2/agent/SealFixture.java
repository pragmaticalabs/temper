package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.DiskArchiveStore;
import org.pragmatica.temper.v2.agent.adapter.DiskRecordWriter;
import org.pragmatica.temper.v2.agent.adapter.HostDirectories;
import org.pragmatica.temper.v2.agent.adapter.RecordEncoding;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.RecordBytes;
import org.pragmatica.temper.v2.agent.book.RecordCodec;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.book.RecordWriter;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.agent.unit.RecordBuilder;
import org.pragmatica.temper.v2.agent.unit.FindingsSource;
import org.pragmatica.temper.v2.agent.unit.RecordFindings;
import org.pragmatica.temper.v2.agent.unit.SealJob;
import org.pragmatica.temper.v2.agent.unit.Sealer;
import org.pragmatica.temper.v2.agent.window.WindowReader;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Counts.PluginCount;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Unit.unit;

/// One ended unit on a fake host, and a `Sealer` over it whose every seam writes into ONE ordered log: the unit's `show`, the
/// window's reads, the record write and the stop. The in-memory ticket directory sees what the fake writer writes, so the
/// sealed marker is what the writer made, not a flag.
final class SealFixture {
    static final TicketId TICKET = TicketId.fromWire("t1");
    static final String JOB = "temper.slice/temper-job-t1.service";
    /// Distinct, non-zero figures: a record that carries a default zero instead of these is visible.
    static final RecordFindings FINDINGS = RecordFindings.recordFindings(Counts.counts(PluginCount.pluginCount(40, 2), PluginCount.pluginCount(12, 1)),
                                                                         ManifestResult.manifestResult(Set.of("ATest", "BTest"), Set.of("ATest", "CTest")),
                                                                         Summary.summary(List.of("ATest#first", "BTest#second"), "boom\nat Foo.bar\n"));
    static final UtcInstant SUBMITTED = UtcInstant.fromWire("2026-12-04T20:40:00Z");

    final List<String> events = new ArrayList<>();
    final FakeTickets tickets = FakeTickets.empty().bare("t1");
    final List<RecordBytes> written = new ArrayList<>();
    private final WindowFixture host;
    private final Path root;
    private Path archives;
    private String show;
    private RecordCodec codec = RecordEncoding.jsonCodec();
    private FindingsSource findings = id -> Result.success(FINDINGS);
    private TicketFiles files = tickets;
    private RecordWriter writer = this::write;
    private Option<Result<Unit>> writeFails = Option.none();
    private Option<Result<Unit>> stopFails = Option.none();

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

    SealFixture findings(FindingsSource value) {
        findings = value;
        return this;
    }

    SealFixture codec(RecordCodec value) {
        codec = value;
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
        return unchecked(() -> Files.readAllBytes(archives.resolve("t1").resolve(UploadPaths.ARCHIVE)));
    }

    private SealFixture part(String name, byte[] bytes) {
        unchecked(() -> Files.write(ticketDir().resolve(name), bytes));
        return this;
    }

    private Path ticketDir() {
        return unchecked(() -> Files.createDirectories(archives.resolve("t1")));
    }

    private static <T> T unchecked(ThrowingFn0<T> read) {
        return Result.lift(Causes::fromThrowable, read).unwrap();
    }

    /// The record goes to a real disk and is read back from it: `dir/<id>/record.json`.
    SealFixture onDisk(Path dir) {
        files = new DiskTickets(dir);
        archives = dir;
        writer = DiskRecordWriter.diskRecordWriter(dir);
        return this;
    }

    SealFixture writeFails(Result<Unit> failure) {
        writeFails = Option.some(failure);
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
        tickets.file("t1", BookPaths.SEALED, text);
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
        var baseline = windows().baseline().unwrap();

        events.clear();
        return SealJob.sealJob(RecordBuilder.recordBuilder(TICKET, "cloudbb-9", 7, "v2-test", SUBMITTED, Option.none(), cancelRequested),
                               baseline,
                               List.of(JOB));
    }

    Sealer sealer() {
        return Sealer.sealer(this::run, windows(), BookStores.jsonStore(files), codec, writer, this::stop, findings, DiskArchiveStore.diskArchiveStore(archives));
    }

    private Result<CommandOutput> run(List<String> argv) {
        events.add(label(argv));
        return argv.contains("temper-job-t1")
               ? Result.success(CommandOutput.commandOutput(0, show))
               : host.runner().run(argv);
    }

    private static String label(List<String> argv) {
        return argv.contains("temper-job-t1")
               ? "show-unit"
               : argv.getFirst().equals("journalctl")
                 ? "journal"
                 : "docker-unit";
    }

    private Result<Unit> write(TicketId id, RecordBytes bytes) {
        events.add("write");
        written.add(bytes);
        return writeFails.or(() -> Result.success(placed(id, bytes)));
    }

    private Unit placed(TicketId id, RecordBytes bytes) {
        tickets.file(id.value(), BookPaths.SEALED, new String(bytes.bytes(), StandardCharsets.UTF_8));
        return unit();
    }

    private Result<Unit> stop(TicketId id) {
        events.add("stop");
        return stopFails.or(() -> Result.success(unit()));
    }
}
