package org.pragmatica.temper.v2.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.pragmatica.lang.Contract;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.ReportEntries.Entry;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;


/// `temper fetch <id> <dir>`: the `TEST-*.xml` files of the ticket's `reports.xml` written below `<dir>` at their workspace paths.
/// A `<dir>` that already holds such a file is refused. A path that would leave `<dir>` refuses the whole document before any file
/// is written. A path the run left more than once (kept runs) goes under `again-<n>/` from its second time on. A report that is not
/// whole is not written but named, and the code is then `INCOMPLETE` (15), as it is when the seal cut the document.
public sealed interface FetchVerb {
    String USAGE = "usage: temper fetch <id> <dir>";
    String PREFIX = "TEST-";
    String SUFFIX = ".xml";
    String AGAIN = "again-";
    Set<String> UNSAFE = Set.of("", ".", "..");

    /// The files to write, by the path below the directory, and what has to be said about them.
    record Plan(List<Entry> files, String note) {
        static Plan plan(List<Entry> files, String note) {
            return new Plan(files, note);
        }
    }

    static Cli.Answer fetch(List<String> args, Env env) {
        return Flags.parse(args,
                           Set.of(),
                           Set.of())
                    .flatMap(flags -> flags.positional()
                                           .size() == 2
                                      ? into(flags.positional().getFirst(),
                                             flags.positional().getLast(),
                                             env)
                                      : Refusal.usage(USAGE).<Cli.Answer> result())
                    .fold(Cli::failed, answer -> answer);
    }

    private static Result<Cli.Answer> into(String id, String dir, Env env) {
        return empty(dir).flatMap(root -> ReportsVerbs.read(id, env)
                                                      .flatMap(served -> unpacked(root, served)));
    }

    /// The directory, holding no report file yet (it need not exist).
    private static Result<Path> empty(String dir) {
        return Result.lift(cause -> Refusal.usage("fetch: cannot read " + dir + ": " + cause),
                           (ThrowingFn0<Path>)() -> Path.of(dir).toAbsolutePath()
                                                        .normalize())
                     .flatMap(root -> holdsReports(root).flatMap(holds -> holds
                                                                          ? Refusal.usage("fetch: " + dir
                                                                                          + " already holds report files").<Path> result()
                                                                          : Result.success(root)));
    }

    private static Result<Boolean> holdsReports(Path root) {
        return Result.lift(cause -> Refusal.usage("fetch: cannot read " + root + ": " + cause),
                           (ThrowingFn0<Boolean>)() -> Files.exists(root) && anyReport(root));
    }

    private static boolean anyReport(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.anyMatch(path -> path.getFileName() != null && isReportName(path.getFileName().toString()));
        }
    }

    private static boolean isReportName(String name) {
        return name.startsWith(PREFIX) && name.endsWith(SUFFIX);
    }

    private static Result<Cli.Answer> unpacked(Path root, ReportsVerbs.Served served) {
        var entries = ReportEntries.entries(served.document());
        var plan = planned(entries);
        var skipped = entries.stream().filter(entry -> !entry.whole()).count();

        return written(root, plan.files()).map(count -> Cli.Answer.answer(served.whole() && skipped == 0
                                                                          ? 0
                                                                          : ReportsVerbs.INCOMPLETE,
                                                                          count + " report files written below " + root + "\n",
                                                                          served.note() + plan.note()));
    }

    private static Plan planned(List<Entry> entries) {
        var times = new HashMap<String, Integer>();
        var files = new ArrayList<Entry>();
        var note = new StringBuilder();

        entries.forEach(entry -> place(entry, times, files, note));

        return Plan.plan(List.copyOf(files), note.toString());
    }

    @Contract
    private static void place(Entry entry, HashMap<String, Integer> times, List<Entry> files, StringBuilder note) {
        var path = entry.path().or("a report cut inside its first line");

        if (!entry.whole()) {
            note.append("not written, not whole: ").append(path).append('\n');
        } else if (isReportName(path.substring(path.lastIndexOf('/') + 1))) {
            var time = times.merge(path, 1, Integer::sum);

            files.add(time == 1
                      ? entry
                      : repeated(entry, AGAIN + time + "/" + path, note));
        }
    }

    private static Entry repeated(Entry entry, String path, StringBuilder note) {
        note.append("left more than once by the run, also written as ").append(path).append('\n');

        return Entry.entry(Option.some(path), entry.content(), true);
    }

    /// Every path is checked before the first file is written.
    private static Result<Integer> written(Path root, List<Entry> files) {
        return Result.allOf(files.stream().map(entry -> inside(root, entry.path().or(""))).toList())
                     .mapError(cause -> ReadFailure.Protocol.protocol("reports", cause.message()))
                     .flatMap(targets -> stored(root, targets, files));
    }

    private static Result<Path> inside(Path root, String path) {
        var named = Stream.of(path.split("/", -1)).noneMatch(UNSAFE::contains);

        return Result.lift(cause -> Refusal.usage("a report path cannot be a file name: " + cause),
                           (ThrowingFn0<Path>)() -> root.resolve(path).normalize())
                     .filter(Refusal.usage("a report path leaves the directory: " + path),
                             target -> named && target.startsWith(root));
    }

    private static Result<Integer> stored(Path root, List<Path> targets, List<Entry> files) {
        return Result.lift(cause -> Refusal.usage("fetch: stopped with " + root + " partly written: " + cause),
                           (ThrowingFn0<Integer>)() -> storeAll(root, targets, files));
    }

    private static int storeAll(Path root, List<Path> targets, List<Entry> files) throws IOException {
        Files.createDirectories(root);

        for (var index = 0; index < targets.size(); index++) {
            store(root,
                  targets.get(index),
                  files.get(index).content());
        }

        return targets.size();
    }

    /// A link already below the directory must not carry the file out of it, so the nearest directory that exists is checked by
    /// its real path; `CREATE_NEW` refuses a file that is there, a link included.
    @Contract
    private static void store(Path root, Path target, String content) throws IOException {
        var existing = target.getParent();

        while (!Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            existing = existing.getParent();
        }

        if (!existing.toRealPath()
                     .startsWith(root.toRealPath())) {
            throw new IOException(existing + " links out of the directory");
        }

        Files.createDirectories(target.getParent());
        Files.writeString(target, content, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
    }

    record unused() implements FetchVerb {}
}
