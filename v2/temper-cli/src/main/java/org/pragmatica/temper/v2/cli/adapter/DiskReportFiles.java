package org.pragmatica.temper.v2.cli.adapter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.ReportFiles;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;


/// `ReportFiles` on disk, UTF-8. `CREATE_NEW` refuses a file that is there, a link included; a link already below a directory
/// must not carry a file out of it, so the nearest directory that exists is checked by its real path.
public record DiskReportFiles() implements ReportFiles {
    public static final DiskReportFiles DISK = new DiskReportFiles();
    private static final Set<String> UNSAFE = Set.of("", ".", "..");

    @Override
    public Result<Unit> writeNew(String file, String text) {
        return Result.lift(cause -> Refusal.usage("reports: cannot write " + file + ", which must not exist: " + cause),
                           (ThrowingFn0<Path>)() -> Files.writeString(Path.of(file),
                                                                      text,
                                                                      StandardCharsets.UTF_8,
                                                                      StandardOpenOption.CREATE_NEW))
                     .mapToUnit();
    }

    @Override
    public Result<String> emptyRoot(String dir) {
        return Result.lift(cause -> Refusal.usage("fetch: cannot read " + dir + ": " + cause),
                           (ThrowingFn0<Path>)() -> Path.of(dir)
                                                        .toAbsolutePath()
                                                        .normalize())
                     .flatMap(DiskReportFiles::unused);
    }

    @Override
    public Result<Unit> store(String root, List<Report> reports) {
        var base = Path.of(root);

        return Result.allOf(reports.stream().map(report -> inside(base,
                                                                  report.path())).toList())
                     .mapError(cause -> ReadFailure.Protocol.protocol("reports",
                                                                      cause.message()))
                     .flatMap(targets -> stored(base, targets, reports));
    }

    private static Result<String> unused(Path root) {
        return Result.lift(cause -> Refusal.usage("fetch: cannot read " + root + ": " + cause),
                           (ThrowingFn0<Boolean>)() -> Files.exists(root) && anyReport(Files.walk(root)))
                     .flatMap(holds -> holds
                                       ? Refusal.usage("fetch: " + root + " already holds report files").<String> result()
                                       : Result.success(root.toString()));
    }

    /// Errors of the walk, the lazy ones included, are caught by the lift around the call.
    private static boolean anyReport(Stream<Path> walked) {
        try (walked) {
            return walked.anyMatch(path -> path.getFileName() != null && ReportFiles.isReportName(path.getFileName()
                                                                                                      .toString()));
        }
    }

    private static Result<Path> inside(Path root, String path) {
        var named = Stream.of(path.split("/", -1)).noneMatch(UNSAFE::contains);

        return Result.lift(cause -> Refusal.usage("a report path cannot be a file name: " + cause),
                           (ThrowingFn0<Path>)() -> root.resolve(path)
                                                        .normalize())
                     .filter(Refusal.usage("a report path leaves the directory: " + path),
                             target -> named && target.startsWith(root));
    }

    private static Result<Unit> stored(Path root, List<Path> targets, List<Report> reports) {
        var done = madeDirectories(root);

        for (var index = 0; index < targets.size(); index++) {
            var target = targets.get(index);
            var content = reports.get(index).content();

            done = done.flatMap(_ -> placed(root, target, content));
        }

        return done;
    }

    private static Result<Unit> madeDirectories(Path directory) {
        return Result.lift(cause -> partly(directory,
                                           cause.toString()),
                           (ThrowingFn0<Path>)() -> Files.createDirectories(directory))
                     .mapToUnit();
    }

    private static Result<Unit> placed(Path root, Path target, String content) {
        return Result.lift(cause -> partly(root,
                                           cause.toString()),
                           (ThrowingFn0<Boolean>)() -> nearest(target.getParent()).toRealPath()
                                                              .startsWith(root.toRealPath()))
                     .filter(partly(root,
                                    target.getParent() + " links out of the directory"),
                             inside -> inside)
                     .flatMap(_ -> madeDirectories(target.getParent()))
                     .flatMap(_ -> Result.lift(cause -> partly(root,
                                                               cause.toString()),
                                               (ThrowingFn0<Path>)() -> Files.writeString(target,
                                                                                          content,
                                                                                          StandardCharsets.UTF_8,
                                                                                          StandardOpenOption.CREATE_NEW)))
                     .mapToUnit();
    }

    private static Path nearest(Path directory) {
        var existing = directory;

        while (!Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            existing = existing.getParent();
        }

        return existing;
    }

    private static Refusal partly(Path root, String cause) {
        return Refusal.usage("fetch: stopped with " + root + " partly written: " + cause);
    }
}
