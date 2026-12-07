package org.pragmatica.temper.v2.agent.adapter;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.report.LaunchMarker;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The WRITER of the archive's two parts (C-ARCHIVE-PRODUCER): at the seal the agent puts `log-tail.txt` and `reports.xml` on the ticket's directory,
/// from what the unit left under `<out>/<id>` and the workspace `<ws>/<id>`, where `DiskArchiveStore` reads them. The agent writes them (not `job.sh`) because the reports'
/// guards are the agent's (`ReportCounter`: regular files, no link followed, written after the launch marker), so the archive holds exactly the files the record's counts came from, and
/// the seal is the one place that knows the run has ended.
///
/// `log-tail.txt` is the build log in the order it was written: the gate's log, then each run's `mvn.log` by run number. It is the WHOLE log, streamed, never cut here: the cut to the last
/// `ArchiveTars.LOG_LIMIT` bytes is `ArchiveTars`', so the `cuts` the record names are exact. `reports.xml` is one `<reports>` document with a `<report path="...">` per report file
/// of the run (the `TEST-*.xml` of surefire and failsafe in the workspace and in the runs `job.sh` kept), the XML declaration of each dropped so the whole is well formed MARKED GUESS: the member's format is the design's
/// "the report XML" and names nothing more. A unit that never ran (no launch marker) leaves no reports part; a part that cannot be written is a failure, never an empty part.
public sealed interface ArchiveParts {
    String GATE_LOG = "gate.log";
    String BUILD_LOG = "mvn.log";
    String ROOT = "reports";
    String ENTRY = "report";

    /// A ticket the unit left no output for (it never started: no `<out>/<id>`) has nothing to write; the parts stay as they are, and a part proven absent reads as empty.
    static Result<Unit> written(Path ticket, Path workspace, Path run) {
        return Files.isDirectory(run, LinkOption.NOFOLLOW_LINKS)
               ? produced(ticket, workspace, run)
               : success(unit());
    }

    private static Result<Unit> produced(Path ticket, Path workspace, Path run) {
        return Result.lift(unusable(ticket),
                           (ThrowingFn0<Path>)() -> Files.createDirectories(ticket))
                     .flatMap(_ -> logWritten(ticket.resolve(UploadPaths.LOG_TAIL),
                                              run))
                     .flatMap(_ -> reportsWritten(ticket.resolve(UploadPaths.REPORTS),
                                                  workspace,
                                                  run));
    }

    private static Result<Unit> logWritten(Path target, Path run) {
        return logs(run).flatMap(sources -> concatenated(target, sources));
    }

    /// The sources streamed one after another into the target: the log is never held whole.
    private static Result<Unit> concatenated(Path target, List<Path> sources) {
        return Result.lift(unusable(target),
                           (ThrowingFn0<Unit>)() -> {
                               try (var output = Files.newOutputStream(target,
                                                                       StandardOpenOption.CREATE,
                                                                       StandardOpenOption.TRUNCATE_EXISTING,
                                                                       StandardOpenOption.WRITE)) {
                               for (var source : sources) {
                               try (var input = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS)) {
                               input.transferTo(output);
                           }
                           }
                           }

                               return unit();
                           });
    }

    /// The gate's log, then each run's log by number: regular files only, a link is not followed (the unit wrote them).
    private static Result<List<Path>> logs(Path run) {
        return Result.lift(unusable(run),
                           (ThrowingFn0<List<Path>>)() -> {
                               var runs = run.resolve(ReportFindings.RUNS);

                               if (!Files.isDirectory(runs, LinkOption.NOFOLLOW_LINKS)) {
                               return List.of(run.resolve(GATE_LOG))
                                          .stream()
                                          .filter(file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                                          .toList();
                           }

                               try (var numbered = Files.list(runs)) {
                               return Stream.concat(Stream.of(run.resolve(GATE_LOG)),
                                                    numbered.filter(directory -> number(directory) >= 0)
                                                            .sorted((left, right) -> Integer.compare(number(left),
                                                                                                     number(right)))
                                                            .map(directory -> directory.resolve(BUILD_LOG))
                                                            .toList()
                                                            .stream())
                                            .filter(file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                                            .toList();
                           }
                           });
    }

    private static int number(Path directory) {
        var name = directory.getFileName().toString();

        return name.chars()
                   .allMatch(Character::isDigit) && name.length() < 9 && !name.isEmpty() && Files.isDirectory(directory,
                                                                                                              LinkOption.NOFOLLOW_LINKS)
               ? Integer.parseInt(name)
               : -1;
    }

    private static Result<Unit> reportsWritten(Path target, Path workspace, Path run) {
        return Files.exists(run.resolve(ReportFindings.MARKER), LinkOption.NOFOLLOW_LINKS)
               ? ReportFindings.marker(run).flatMap(marker -> collected(target, workspace, run, marker))
               : success(unit());
    }

    private static Result<Unit> collected(Path target, Path workspace, Path run, LaunchMarker marker) {
        var kept = run.resolve(ReportFindings.RUNS);

        return Result.allOf(Stream.of(workspace, kept)
                                  .filter(root -> Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS))
                                  .map(root -> entries(root,
                                                       marker,
                                                       root.equals(kept)))
                                  .toList()).flatMap(parts -> document(target,
                                                                       parts.stream().flatMap(List::stream).toList()));
    }

    private static Result<List<byte[]>> entries(Path root, LaunchMarker marker, boolean keptRuns) {
        return ReportCounter.reports(root, marker).flatMap(files -> Result.allOf(files.stream()
                                                                                      .map(file -> entry(root,
                                                                                                         file,
                                                                                                         keptRuns))
                                                                                      .toList()));
    }

    private static Result<byte[]> entry(Path root, Path file, boolean keptRuns) {
        return bytesOf(file).map(xml -> entryOf(pathOf(root, file, keptRuns), xml));
    }

    /// The one read of a report file, without following a link.
    private static Result<byte[]> bytesOf(Path file) {
        return Result.lift(unusable(file),
                           (ThrowingFn0<byte[]>)() -> {
                               try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                               return input.readAllBytes();
                           }
                           });
    }

    private static byte[] entryOf(String path, byte[] xml) {
        var body = new String(xml, StandardCharsets.UTF_8).replaceFirst("^\\uFEFF?\\s*<\\?xml[^>]*\\?>", "");

        return ("<" + ENTRY + " path=\"" + escaped(path) + "\">\n" + body + "\n</" + ENTRY + ">\n").getBytes(StandardCharsets.UTF_8);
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

    private static Result<Unit> document(Path target, List<byte[]> entries) {
        var out = new ByteArrayOutputStream();

        out.writeBytes(("<" + ROOT + ">\n").getBytes(StandardCharsets.UTF_8));
        entries.forEach(out::writeBytes);
        out.writeBytes(("</" + ROOT + ">\n").getBytes(StandardCharsets.UTF_8));

        return Result.lift(unusable(target),
                           (ThrowingFn0<Path>)() -> Files.write(target,
                                                                out.toByteArray(),
                                                                StandardOpenOption.CREATE,
                                                                StandardOpenOption.TRUNCATE_EXISTING,
                                                                StandardOpenOption.WRITE))
                     .mapToUnit();
    }

    private static Fn1<Cause, Throwable> unusable(Path path) {
        return thrown -> UnitError.ArchiveNotBuilt.archiveNotBuilt(path.toString(),
                                                                   Causes.fromThrowable(thrown).message());
    }

    record unused() implements ArchiveParts {}
}
