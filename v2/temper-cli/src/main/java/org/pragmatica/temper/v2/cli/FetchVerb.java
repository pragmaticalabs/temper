package org.pragmatica.temper.v2.cli;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

import org.pragmatica.lang.Contract;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.ReportEntries.Entry;
import org.pragmatica.temper.v2.cli.ReportFiles.Report;


/// `temper fetch <id> <dir>`: the `TEST-*.xml` files of the ticket's `reports.xml` written below `<dir>` at their workspace paths.
/// A `<dir>` that already holds such a file is refused. A path that would leave `<dir>` refuses the whole document before any file
/// is written. A path the run left more than once (kept runs) goes under `again-<n>/` from its second time on. A report that is not
/// whole is not written but named, and the code is then `INCOMPLETE` (15), as it is when the seal cut the document.
public sealed interface FetchVerb {
    String USAGE = "usage: temper fetch <id> <dir>";
    String AGAIN = "again-";

    /// The files to write, by the path below the directory, and what has to be said about them.
    record Plan(List<Report> files, String note) {
        static Plan plan(List<Report> files, String note) {
            return new Plan(files, note);
        }
    }

    static Cli.Answer fetch(List<String> args, Env env) {
        return Flags.parse(args,
                           Set.of(),
                           Set.of())
                    .flatMap(flags -> named(flags.positional(),
                                            env))
                    .fold(Cli::failed, answer -> answer);
    }

    private static Result<Cli.Answer> named(List<String> positional, Env env) {
        return positional.size() == 2
               ? into(positional.getFirst(), positional.getLast(), env)
               : Refusal.usage(USAGE).result();
    }

    private static Result<Cli.Answer> into(String id, String dir, Env env) {
        return env.files()
                  .emptyRoot(dir)
                  .flatMap(root -> ReportsVerbs.read(id, env).flatMap(served -> unpacked(root,
                                                                                         served,
                                                                                         env.files())));
    }

    private static Result<Cli.Answer> unpacked(String root, ReportsVerbs.Served served, ReportFiles disk) {
        var entries = ReportEntries.entries(served.document());
        var plan = planned(entries);
        var code = served.whole() && entries.stream().allMatch(Entry::whole)
                   ? 0
                   : ReportsVerbs.INCOMPLETE;

        return disk.store(root,
                          plan.files())
                   .map(_ -> Cli.Answer.answer(code,
                                               plan.files().size() + " report files written below " + root + "\n",
                                               served.note() + plan.note()));
    }

    private static Plan planned(List<Entry> entries) {
        var times = new HashMap<String, Integer>();
        var files = new ArrayList<Report>();
        var note = new StringBuilder();

        entries.forEach(entry -> place(entry, times, files, note));

        return Plan.plan(List.copyOf(files), note.toString());
    }

    @Contract
    private static void place(Entry entry, HashMap<String, Integer> times, List<Report> files, StringBuilder note) {
        var path = entry.path().or("a report cut inside its first line");

        if (!entry.whole()) {
            note.append("not written, not whole: ").append(path).append('\n');
        } else if (ReportFiles.isReportName(path.substring(path.lastIndexOf('/') + 1))) {
            var time = times.merge(path, 1, Integer::sum);

            files.add(Report.report(time == 1
                                    ? path
                                    : repeated(path, time, note),
                                    entry.content()));
        }
    }

    private static String repeated(String path, int time, StringBuilder note) {
        var moved = AGAIN + time + "/" + path;

        note.append("left more than once by the run, also written as ").append(moved).append('\n');

        return moved;
    }

    record unused() implements FetchVerb {}
}
