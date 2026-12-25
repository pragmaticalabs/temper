package org.pragmatica.temper.v2.agent.adapter;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.report.LaunchMarker;
import org.pragmatica.temper.v2.agent.seam.HostError.Absent;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.option;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The WRITER of the archive's two parts (C-ARCHIVE-PRODUCER): at the seal the agent puts `log-tail.txt` and `reports.xml` on the ticket's directory,
/// from what the unit left under `<out>/<id>` and the workspace `<ws>/<id>`, where `DiskArchiveStore` reads them. The agent writes them (not `job.sh`) because the reports'
/// guards are the agent's (`ReportCounter`: regular files, no link followed, written after the launch marker), so the archive holds exactly the files the record's counts came from, and
/// the seal is the one place that knows the run has ended.
///
/// `log-tail.txt` is the build log in the order it was written: the bootstrap pre-step's, the effective-POM step's when it did not finish, each run's `mvn.log` by run number, then a mutate unit's `mutate.log` (#437) or a script unit's `script.log` (#550), and last the `no-output` of a job that hung (#596). The cut takes the front, so the pre-steps' logs go before the runs'. It is the WHOLE log, streamed, never cut here: the cut to the last
/// `ArchiveTars.LOG_LIMIT` bytes is `ArchiveTars`', so the `cuts` the record names are exact. `reports.xml` is one `<reports>` document with a `<report path="...">` per report file
/// of the run (the `TEST-*.xml` of surefire and failsafe in the workspace and in the runs `job.sh` kept), the XML declaration of each dropped so the whole is well formed MARKED GUESS: the member's format is the design's
/// "the report XML" and names nothing more. #583: a failing report too large for its share of the room keeps its start and its end, and the run's dumps stand after the failing reports as `<dump path="...">` entries. The dumps are extra material and never change a job's outcome: one that cannot be read is an entry that says so, never a failure. A unit that never ran (no launch marker) leaves no reports part; a part that cannot be written is a failure, never an empty part.
public sealed interface ArchiveParts {
    String BUILD_LOG = "mvn.log";
    /// #437: a MUTATE unit execs its driver before the runs loop, so `runs/` is empty; the control's and every mutant's maven output is appended to `<out>/mutate.log` (`job.sh`, `JobFile`). It is the mutate ticket's build log, read after the run logs.
    /// Known limit (CTO, #443): the record keeps only the last `ArchiveTars.LOG_LIMIT` bytes, so on a GREEN control with much mutant output the control's own
    /// output can fall out of the kept tail. Accepted: the log exists to diagnose a red control or a failed run, and both end right after their output.
    String MUTATE_LOG = "mutate.log";
    /// #550: a SCRIPT unit's only log, both streams of the script; `job.sh` makes it only when it starts the script, so it also says whose exit code the unit's is (`ReportFindings`).
    String SCRIPT_LOG = "script.log";
    /// #379: the `--bootstrap` pre-step's own log and exit (`job.sh`), kept apart from the runs'. It is in the log tail however the job ended (#596: a hang after it left a ticket with no log at all).
    String BOOTSTRAP_LOG = "bootstrap.log";
    /// The effective-POM step's log and exit; without the exit the step did not finish, and its log is in the tail (#596).
    String POM_LOG = "pom.log";
    String POM_EXIT = "pom-exit";
    /// #596: the process list and the java stacks of a job that hung, at most 256 KB; `job.sh` leaves it exactly when its watcher ended the job.
    String NO_OUTPUT = "no-output";
    /// Beside it only when `job.sh` proved that no test ran when the job hung.
    String NO_OUTPUT_NO_TEST = "no-output-no-test";
    String ROOT = "reports";
    String ENTRY = "report";
    String DUMP = "dump";
    /// MARKED GUESS (#583): a dump keeps its first 128 KiB, and the entries of all dumps of a ticket together about 512 KiB (the last one in may pass it by what escaping adds); three were seen, of 30 to 78 KB.
    int DUMP_LIMIT = 128<< 10;
    int DUMPS_LIMIT = 512<< 10;
    /// MARKED GUESS: so many of the dumps left out are named, the rest counted.
    int LEFT_OUT_NAMED = 20;

    /// A report with a failure or an error holds one of these (a scan of the bytes: the same test the document has always made of the entry's text).
    List<byte[]> FAILURE_MARKS = List.of("<failure".getBytes(StandardCharsets.ISO_8859_1),
                                         "<error".getBytes(StandardCharsets.ISO_8859_1));

    /// A ticket the unit left no output for (it never started: no `<out>/<id>`) has nothing to write; the parts stay as they are, and a part proven absent reads as empty.
    /// "No output" is the three-way answer (`directory`): a run directory that cannot be seen fails the seal, it is never taken for an absent one.
    /// The answer is the bytes of failing reports left out of the document (#583), so the cut the record names stays exact.
    static Result<Long> written(Path ticket, Path workspace, Path run) {
        return directory(run).flatMap(there -> there
                                               ? produced(ticket, workspace, run)
                                               : success(0L));
    }

    private static Result<Long> produced(Path ticket, Path workspace, Path run) {
        return Result.lift(unusable(ticket),
                           (ThrowingFn0<Path>)() -> Files.createDirectories(ticket))
                     .flatMap(_ -> logWritten(ticket.resolve(UploadPaths.LOG_TAIL),
                                              run))
                     .flatMap(_ -> HostAdapters.headOf(ticket.resolve(UploadPaths.LOG_TAIL),
                                                       0,
                                                       unusable(ticket.resolve(UploadPaths.LOG_TAIL))))
                     .flatMap(log -> reportsWritten(ticket.resolve(UploadPaths.REPORTS),
                                                    workspace,
                                                    run,
                                                    ArchiveTars.reportsRoomAfter(log.length())));
    }

    private static Result<Unit> logWritten(Path target, Path run) {
        return logs(run).flatMap(sources -> concatenated(target, sources));
    }

    /// The sources streamed one after another into the target, which is closed on every way out: the log is never held whole.
    private static Result<Unit> concatenated(Path target, List<Path> sources) {
        return Result.lift(unusable(target),
                           (ThrowingFn0<OutputStream>)() -> Files.newOutputStream(target,
                                                                                  StandardOpenOption.CREATE,
                                                                                  StandardOpenOption.TRUNCATE_EXISTING,
                                                                                  StandardOpenOption.WRITE))
                     .flatMap(output -> closing(output,
                                                appended(output, sources),
                                                target));
    }

    private static Result<Unit> appended(OutputStream output, List<Path> sources) {
        return Result.allOf(sources.stream()
                                   .map(source -> HostAdapters.appendedNoFollow(source,
                                                                                output,
                                                                                unusable(source)))
                                   .toList()).mapToUnit();
    }

    /// A write that failed is the failure returned; a close that failed after a good write is.
    private static Result<Unit> closing(OutputStream output, Result<Unit> written, Path target) {
        var closed = Result.lift(unusable(target), output::close);

        return written.flatMap(_ -> closed);
    }

    /// Each run's log by number: regular files only, a link is not followed (the unit wrote them).
    private static Result<List<Path>> logs(Path run) {
        return Result.all(regularFile(run.resolve(BOOTSTRAP_LOG)),
                          unfinishedPomLog(run),
                          runLogs(run),
                          regularFile(run.resolve(MUTATE_LOG)),
                          regularFile(run.resolve(SCRIPT_LOG)),
                          regularFile(run.resolve(NO_OUTPUT)))
                     .map(ArchiveParts::inOrder);
    }

    private static List<Path> inOrder(Option<Path> bootstrap,
                                      Option<Path> pom,
                                      List<Path> runs,
                                      Option<Path> mutate,
                                      Option<Path> script,
                                      Option<Path> noOutput) {
        return Stream.of(bootstrap.stream(),
                         pom.stream(),
                         runs.stream(),
                         mutate.stream(),
                         script.stream(),
                         noOutput.stream())
                     .flatMap(each -> each)
                     .toList();
    }

    private static Result<Option<Path>> unfinishedPomLog(Path run) {
        return regularFile(run.resolve(POM_EXIT)).flatMap(exit -> exit.isPresent()
                                                                  ? success(Option.<Path> none())
                                                                  : regularFile(run.resolve(POM_LOG)));
    }

    /// #596: the watcher ended the job. FER (degrade forward) when the entry cannot be seen, as `scriptStarted`: the same read fails `logs`, so such a ticket is not sealed on this answer alone.
    static boolean endedWithoutOutput(Path run) {
        return regularFile(run.resolve(NO_OUTPUT)).map(Option::isPresent)
                          .or(false);
    }

    /// FER (degrade forward) when the entry cannot be seen: a test may have run.
    static boolean hungWithNoTest(Path run) {
        return regularFile(run.resolve(NO_OUTPUT_NO_TEST)).map(Option::isPresent)
                          .or(false);
    }

    /// #550: `job.sh` started the ticket's script. FER (degrade forward) when the entry cannot be seen: the exit is then named by its number, as for every other kind; the same read fails `logs`, so such a ticket is not sealed on this answer alone.
    static boolean scriptStarted(Path run) {
        return regularFile(run.resolve(SCRIPT_LOG)).map(Option::isPresent)
                          .or(false);
    }

    static Result<List<Path>> runLogs(Path run) {
        var runs = run.resolve(ReportFindings.RUNS);

        return directory(runs).flatMap(there -> there
                                                ? numbered(runs)
                                                : success(List.<Path> of()))
                        .map(directories -> directories.stream()
                                                       .map(directory -> directory.resolve(BUILD_LOG))
                                                       .toList())
                        .flatMap(ArchiveParts::regularFiles);
    }

    private static Result<List<Path>> regularFiles(List<Path> candidates) {
        return Result.allOf(candidates.stream().map(ArchiveParts::regularFile).toList()).map(found -> found.stream()
                                                                                                           .flatMap(Option::stream)
                                                                                                           .toList());
    }

    private static Result<Option<Path>> regularFile(Path candidate) {
        return kind(candidate, BasicFileAttributes::isRegularFile).map(is -> is
                                                                             ? some(candidate)
                                                                             : Option.<Path> none());
    }

    /// The run directories under `runs`, in the order of their numbers; an entry whose name is not a number, or that is not a directory, is not a run.
    private static Result<List<Path>> numbered(Path runs) {
        return Result.lift(unusable(runs),
                           () -> drained(Files.list(runs)))
                     .flatMap(children -> Result.allOf(children.stream().map(ArchiveParts::numberedRun).toList()))
                     .map(found -> found.stream()
                                        .flatMap(Option::stream)
                                        .sorted(Comparator.comparingLong(Run::number))
                                        .map(Run::directory)
                                        .toList());
    }

    private static List<Path> drained(Stream<Path> children) {
        try (children) {
            return children.toList();
        }
    }

    private static Result<Option<Run>> numberedRun(Path candidate) {
        return isRunName(name(candidate))
               ? directory(candidate).flatMap(there -> there
                                                       ? HostText.number("run directory", name(candidate)).map(number -> some(Run.run(number,
                                                                                                                                      candidate)))
                                                       : Result.<Option<Run>> success(none()))
               : Result.<Option<Run>> success(none());
    }

    private static boolean isRunName(String name) {
        return ! name.isEmpty()
               && name.length() < 9
               && name.chars()
                      .allMatch(code -> code >= '0' && code <= '9');
    }

    private static String name(Path path) {
        return option(path.getFileName()).map(Path::toString)
                     .or("");
    }

    /// A run directory and its number: the order the logs are written in.
    record Run(long number, Path directory) {
        static Run run(long number, Path directory) {
            return new Run(number, directory);
        }
    }

    /// The three-way answer about a path, by reading its attributes without following a link (never a file-existence probe, which
    /// answers `false` for a path it cannot see): `true` when the path is there and `wanted` holds of it, `false` when it is
    /// proven absent or is something else, and a failure (`ArchiveNotBuilt`) for every other way the read can end.
    private static Result<Boolean> kind(Path path, Predicate<BasicFileAttributes> wanted) {
        return HostAdapters.attributes(path,
                                       thrown -> HostAdapters.failure(thrown,
                                                                      path.toString()),
                                       LinkOption.NOFOLLOW_LINKS)
                           .fold(cause -> absentIsNo(cause, path),
                                 attributes -> success(wanted.test(attributes)));
    }

    private static Result<Boolean> absentIsNo(Cause cause, Path path) {
        return cause instanceof Absent
               ? success(false)
               : UnitError.ArchiveNotBuilt.archiveNotBuilt(path.toString(),
                                                           cause.message())
                                          .result();
    }

    private static Result<Boolean> directory(Path path) {
        return kind(path, BasicFileAttributes::isDirectory);
    }

    private static Result<Boolean> present(Path path) {
        return kind(path, _ -> true);
    }

    private static Result<Long> reportsWritten(Path target, Path workspace, Path run, int room) {
        return present(run.resolve(ReportFindings.MARKER)).flatMap(there -> there
                                                                            ? ReportFindings.marker(run).flatMap(marker -> collected(target,
                                                                                                                                     workspace,
                                                                                                                                     run,
                                                                                                                                     marker,
                                                                                                                                     room))
                                                                            : success(0L));
    }

    private static Result<Long> collected(Path target, Path workspace, Path run, LaunchMarker marker, int room) {
        var kept = run.resolve(ReportFindings.RUNS);

        return gathered(workspace, kept, (root, keptRuns) -> partsUnder(root, marker, keptRuns)).flatMap(parts -> document(target,
                                                                                                                           parts,
                                                                                                                           dumpsOf(workspace,
                                                                                                                                   kept,
                                                                                                                                   marker),
                                                                                                                           room));
    }

    /// Never a failure: a tree that cannot be walked for its dumps is said in their place.
    private static byte[] dumpsOf(Path workspace, Path kept, LaunchMarker marker) {
        return gathered(workspace, kept, (root, keptRuns) -> dumpsUnder(root, marker, keptRuns)).fold(_ -> entry("more",
                                                                                                                 "the dumps could not be looked for"),
                                                                                                      ArchiveParts::dumpEntries);
    }

    private static <T> Result<List<T>> gathered(Path workspace, Path kept, Fn2<Result<List<T>>, Path, Boolean> under) {
        return Result.all(under.apply(workspace, false),
                          under.apply(kept, true))
                     .map((ofWorkspace, ofRuns) -> Stream.concat(ofWorkspace.stream(),
                                                                 ofRuns.stream())
                                                         .toList());
    }

    private static Result<List<Dump>> dumpsUnder(Path root, LaunchMarker marker, boolean keptRuns) {
        return directory(root).flatMap(there -> there
                                                ? ReportCounter.dumps(root, marker).map(files -> files.stream()
                                                                                                      .map(file -> new Dump(file,
                                                                                                                            pathOf(root,
                                                                                                                                   file,
                                                                                                                                   keptRuns)))
                                                                                                      .toList())
                                                : success(List.<Dump> of()));
    }

    /// A dump file of the run and its path as the document names it.
    record Dump(Path file, String path) {}

    /// The dumps' entries, escaped so the document stays well formed. `DUMPS_LIMIT` is spent by the entries' bytes, the surefire `.dumpstream` files last; what no longer fits is named in the last entry.
    static byte[] dumpEntries(List<Dump> dumps) {
        var entries = new ByteArrayOutputStream();
        var leftOut = new ArrayList<String>();

        for (var dump : streamsLast(dumps)) {
            var left = DUMPS_LIMIT - entries.size();

            if (left > 0) {
                entries.writeBytes(dumpEntry(dump, Math.min(left, DUMP_LIMIT)));
            } else {
                leftOut.add(dump.path());
            }
        }

        if (!leftOut.isEmpty()) {
            entries.writeBytes(entry("more", leftOutText(leftOut)));
        }

        return entries.toByteArray();
    }

    /// A stable sort: within each kind the dumps keep their path order.
    private static List<Dump> streamsLast(List<Dump> dumps) {
        return dumps.stream()
                    .sorted(Comparator.comparing(dump -> ReportCounter.isDumpStream(dump.file())))
                    .toList();
    }

    private static String leftOutText(List<String> paths) {
        var named = paths.stream().limit(LEFT_OUT_NAMED).toList();

        return paths.size()
             + " more dump files, not kept:\n" + String.join("\n", named) + (paths.size() > named.size()
                                                                             ? "\nand " + (paths.size() - named.size())
                                                                              + " more"
                                                                             : "");
    }

    private static byte[] dumpEntry(Dump dump, int limit) {
        return entry(dump.path(),
                     headOf(dump.file(), limit).fold(cause -> "not read: " + cause.message(), ArchiveParts::dumpText));
    }

    /// A heap dump is never opened: its attributes say its size.
    private static Result<HostAdapters.Head> headOf(Path file, int limit) {
        return ReportCounter.isHeapDump(file)
               ? HostAdapters.attributes(file, ArchiveParts::named, LinkOption.NOFOLLOW_LINKS).map(attributes -> HostAdapters.Head.head(new byte[0],
                                                                                                                                        attributes.size()))
               : HostAdapters.headOf(file, limit, ArchiveParts::named);
    }

    /// The exception's name says why in a word; its own text would be a stack trace.
    private static Cause named(Throwable thrown) {
        return Causes.cause(thrown.getClass().getSimpleName());
    }

    private static String dumpText(HostAdapters.Head head) {
        var text = new String(head.first(), StandardCharsets.UTF_8);

        return head.length() > head.first().length
               ? text + "\n[first " + head.first().length + " of " + head.length() + " bytes]"
               : text;
    }

    private static byte[] entry(String path, String text) {
        return ("<" + DUMP + " path=\"" + escaped(path) + "\">\n" + escaped(text) + "\n</" + DUMP + ">\n").getBytes(StandardCharsets.UTF_8);
    }

    /// A root that is not there holds no reports.
    private static Result<List<Part>> partsUnder(Path root, LaunchMarker marker, boolean keptRuns) {
        return directory(root).flatMap(there -> there
                                                ? parts(root, marker, keptRuns)
                                                : success(List.<Part> of()));
    }

    private static Result<List<Part>> parts(Path root, LaunchMarker marker, boolean keptRuns) {
        return ReportCounter.reports(root, marker).flatMap(files -> Result.allOf(files.stream()
                                                                                      .map(file -> part(root,
                                                                                                        file,
                                                                                                        keptRuns))
                                                                                      .toList()));
    }

    /// One report file, read once in bounded chunks to learn what the document needs of it before any of it is written: where its content starts (past its XML declaration), how long it is, and whether it
    /// holds a failure or an error. Only these few numbers are kept per file, never the file (C-378: the archive never holds more than one report in memory).
    private static Result<Part> part(Path root, Path file, boolean keptRuns) {
        return HostAdapters.scannedNoFollow(file, FAILURE_MARKS, ArchiveParts::afterDeclaration, unusable(file)).map(scanned -> Part.part(file,
                                                                                                                                          pathOf(root,
                                                                                                                                                 file,
                                                                                                                                                 keptRuns),
                                                                                                                                          scanned));
    }

    /// One report in the document: the entry's opening and closing text around the file's bytes as written, less an XML declaration at the start (a second declaration inside the root would not be well formed).
    /// `length` is the entry's bytes in the document, the key the failing reports are ordered by. `cut` bytes are left out of its middle (#583): the opening text then says how many, and a line stands in their place.
    record Part(Path file, String path, int from, long size, boolean failing, long cut) {
        static Part part(Path file, String path, HostAdapters.Scanned scanned) {
            return new Part(file, path, scanned.from(), scanned.size(), scanned.found(), 0);
        }

        byte[] opening() {
            return ("<" + ENTRY + " path=\"" + escaped(path) + (cut > 0
                                                                ? "\" cut=\"" + cut
                                                                : "") + "\">\n").getBytes(StandardCharsets.UTF_8);
        }

        byte[] closing() {
            return ("\n</" + ENTRY + ">\n").getBytes(StandardCharsets.UTF_8);
        }

        byte[] gap() {
            return ("\n[" + cut + " bytes left out]\n").getBytes(StandardCharsets.UTF_8);
        }

        long length() {
            return opening().length + (size - from) + closing().length;
        }

        /// The entry in at most `share` bytes. The texts of the largest possible cut are reckoned, so the entry never comes out longer.
        Part within(long share) {
            var most = new Part(file, path, from, size, failing, Math.max(size - from, 1));
            var kept = Math.max(share - most.opening().length - most.gap().length - most.closing().length,
                                0);

            return length() <= share
                   ? this
                   : new Part(file, path, from, size, failing, Math.max(size - from - kept, 0));
        }

        /// The kept bytes: the first half from the report's start, the rest from its end.
        long head() {
            return (size - from - cut) / 2;
        }

        long tail() {
            return size - from - cut - head();
        }
    }

    /// Where the document starts once its XML declaration is dropped: after a byte-order mark and white space, `<?xml ... ?>` ends at the first `>`
    /// when a `?` precedes it; a document with no declaration starts at 0 (kept whole, as it is).
    private static int afterDeclaration(byte[] xml) {
        var start = hasByteOrderMark(xml)
                    ? byteOrderMark().length
                    : 0;
        var open = IntStream.range(start, xml.length)
                            .filter(index -> !isSpace(xml[index]))
                            .findFirst()
                            .orElse(xml.length);

        return opensDeclaration(xml, open)
               ? declarationEnd(xml, open + declaration().length)
               : 0;
    }

    private static byte[] declaration() {
        return "<?xml".getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] byteOrderMark() {
        return new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    }

    private static boolean hasByteOrderMark(byte[] xml) {
        return xml.length >= byteOrderMark().length && Arrays.equals(xml,
                                                                     0,
                                                                     byteOrderMark().length,
                                                                     byteOrderMark(),
                                                                     0,
                                                                     byteOrderMark().length);
    }

    private static boolean opensDeclaration(byte[] xml, int open) {
        return open + declaration().length <= xml.length && Arrays.equals(xml,
                                                                          open,
                                                                          open + declaration().length,
                                                                          declaration(),
                                                                          0,
                                                                          declaration().length);
    }

    private static boolean isSpace(byte code) {
        return code == ' ' || code == '\t' || code == '\n' || code == 0x0B || code == '\f' || code == '\r';
    }

    /// The index after the declaration's `?>`, or 0 when the first `>` is not preceded by `?` (no declaration ends there).
    private static int declarationEnd(byte[] xml, int from) {
        return IntStream.range(from, xml.length)
                        .filter(index -> xml[index] == '>')
                        .findFirst()
                        .stream()
                        .filter(close -> close > from && xml[close - 1] == '?')
                        .map(close -> close + 1)
                        .findFirst()
                        .orElse(0);
    }

    /// The report's workspace path: a report `job.sh` kept under `runs/<i>/reports/<path>` is the workspace's `<path>`.
    private static String pathOf(Path root, Path file, boolean keptRuns) {
        var relative = root.relativize(file);
        var from = keptRuns
                   ? 2
                   : 0;

        return String.join("/",
                           IntStream.range(Math.min(from,
                                                    relative.getNameCount() - 1),
                                           relative.getNameCount())
                                    .mapToObj(index -> relative.getName(index)
                                                               .toString())
                                    .toList());
    }

    private static String escaped(String text) {
        return text.replace("&", "&amp;")
                   .replace("<", "&lt;")
                   .replace("\"", "&quot;");
    }

    /// The reports with a failure or an error come first, the smaller ones before the larger (a stable sort: equal sizes keep their path order), then the passing reports in path order: the archive's bound cuts `reports.xml` from its back (C-V279-R2 item 2), so what it takes is passing reports, then the largest failing one, and a failure in a small report is never behind a huge one.
    private static List<Part> failingFirst(List<Part> parts) {
        return parts.stream()
                    .filter(Part::failing)
                    .sorted(Comparator.comparingLong(Part::length))
                    .toList();
    }

    /// Every failing report within its share of the room (#583), so a large one no longer pushes out the others: the smaller ones stay whole and leave what they do not need to the larger.
    private static List<Part> shared(List<Part> failing, long room) {
        var share = share(failing, room);

        return failing.stream()
                      .map(part -> part.within(share))
                      .toList();
    }

    /// `failing` is in the order of its lengths: from the first report longer than an equal part of what is left, all are, and that part is the share of each.
    private static long share(List<Part> failing, long room) {
        var left = room;

        for (var at = 0; at < failing.size(); at++) {
            var equal = left / (failing.size() - at);

            if (failing.get(at).length() > equal) {
                return equal;
            }

            left -= failing.get(at).length();
        }

        return Long.MAX_VALUE;
    }

    /// The document streamed to the target, one report at a time: the memory it takes is a copy buffer, whatever the size of the reports (C-378, the 253 MiB ticket that exhausted the agent's heap).
    private static Result<Long> document(Path target, List<Part> parts, byte[] dumps, int room) {
        var failing = shared(failingFirst(parts), room - dumps.length - opened(ROOT).length - closed(ROOT).length);
        var passing = parts.stream().filter(part -> !part.failing()).toList();

        return Result.lift(unusable(target),
                           (ThrowingFn0<OutputStream>)() -> Files.newOutputStream(target,
                                                                                  StandardOpenOption.CREATE,
                                                                                  StandardOpenOption.TRUNCATE_EXISTING,
                                                                                  StandardOpenOption.WRITE))
                     .flatMap(output -> closing(output,
                                                streamed(output,
                                                         failing,
                                                         dumps,
                                                         passing,
                                                         unusable(target)),
                                                target))
                     .map(_ -> failing.stream()
                                      .mapToLong(Part::cut)
                                      .sum());
    }

    private static byte[] opened(String element) {
        return ("<" + element + ">\n").getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] closed(String element) {
        return ("</" + element + ">\n").getBytes(StandardCharsets.UTF_8);
    }

    private static Result<Unit> streamed(OutputStream output,
                                         List<Part> failing,
                                         byte[] dumps,
                                         List<Part> passing,
                                         Fn1<Cause, Throwable> failure) {
        return written(output,
                       opened(ROOT),
                       failure).flatMap(_ -> entriesWritten(output, failing, failure))
                      .flatMap(_ -> written(output, dumps, failure))
                      .flatMap(_ -> entriesWritten(output, passing, failure))
                      .flatMap(_ -> written(output,
                                            closed(ROOT),
                                            failure));
    }

    private static Result<Unit> entriesWritten(OutputStream output, List<Part> parts, Fn1<Cause, Throwable> failure) {
        return parts.stream()
                    .reduce(success(unit()),
                            (done, part) -> done.flatMap(_ -> entryWritten(output, part, failure)),
                            (left, right) -> left);
    }

    private static Result<Unit> entryWritten(OutputStream output, Part part, Fn1<Cause, Throwable> failure) {
        return written(output,
                       part.opening(),
                       failure).flatMap(_ -> part.cut() == 0
                                             ? HostAdapters.appendedFromNoFollow(part.file(),
                                                                                 part.from(),
                                                                                 output,
                                                                                 unusable(part.file()))
                                             : endsWritten(output, part, failure))
                      .flatMap(_ -> written(output,
                                            part.closing(),
                                            failure));
    }

    private static Result<Unit> endsWritten(OutputStream output, Part part, Fn1<Cause, Throwable> failure) {
        return HostAdapters.rangeAppendedNoFollow(part.file(),
                                                  part.from(),
                                                  part.head(),
                                                  output,
                                                  unusable(part.file()))
                           .flatMap(_ -> written(output,
                                                 part.gap(),
                                                 failure))
                           .flatMap(_ -> HostAdapters.rangeAppendedNoFollow(part.file(),
                                                                            part.size() - part.tail(),
                                                                            part.tail(),
                                                                            output,
                                                                            unusable(part.file())));
    }

    private static Result<Unit> written(OutputStream output, byte[] bytes, Fn1<Cause, Throwable> failure) {
        return Result.lift(failure, () -> output.write(bytes));
    }

    private static Fn1<Cause, Throwable> unusable(Path path) {
        return thrown -> UnitError.ArchiveNotBuilt.archiveNotBuilt(path.toString(),
                                                                   Causes.fromThrowable(thrown).message());
    }

    record unused() implements ArchiveParts {}
}
