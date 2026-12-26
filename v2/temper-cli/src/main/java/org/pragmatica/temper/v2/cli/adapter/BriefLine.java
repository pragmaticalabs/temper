package org.pragmatica.temper.v2.cli.adapter;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.LogVerb;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.JobKind;


/// `temper show <id> --brief`: the served ticket body as ONE line of at most 600 characters (C-BUILDS-1221 T5). The CLI reads the
/// verdict and cause the controller served and prints them; it derives nothing (S5:55). MARKED GUESSES: a cause is appended only
/// when it is served, is not `none` and is not already the argument of the verdict text; failures are joined by `; ` and rows by a space;
/// rows are listed in id order; every served text field is cut at 60 code points and the final line is hard-capped at 600.
public sealed interface BriefLine {
    int MAX_LINE = 600;
    int MAX_MESSAGE = 120;
    int MAX_FIELD = 60;
    int MAX_FAILURES = 3;
    String ELLIPSIS = "…";
    /// The name of the archive member that holds the build log.
    String LOG = "log";

    static Result<String> brief(String body) {
        return ProtocolJson.mapper()
                           .readString(body, Served.class)
                           .mapError(cause -> ReadFailure.Protocol.protocol("ticket body",
                                                                            cause.message()))
                           .map(BriefLine::line)
                           .map(BriefLine::hardCap);
    }

    /// The first candidate that fits: the names of the replaced run give way first (to their number), then rows (to none), then failure entries, both from the end.
    private static String line(Served served) {
        var rows = rowsOf(served);
        var failures = failuresOf(served);
        var steps = rows.size() + Math.min(failures.size(), MAX_FAILURES);

        return Stream.concat(Stream.of(render(served, rows, failures, 0) + segment(failedBefore(served, MAX_FAILURES))),
                             IntStream.rangeClosed(0, steps).mapToObj(step -> render(served, rows, failures, step) + segment(failedBefore(served,
                                                                                                                                          0))))
                     .filter(candidate -> candidate.length() <= MAX_LINE)
                     .findFirst()
                     .orElseGet(() -> render(served, rows, failures, steps));
    }

    /// The last guard: whatever the input, the line is at most `MAX_LINE` code points, ending with an ellipsis when it was cut.
    private static String hardCap(String line) {
        return line.codePointCount(0, line.length()) <= MAX_LINE
               ? line
               : line.substring(0, line.offsetByCodePoints(0, MAX_LINE - 1)) + ELLIPSIS;
    }

    private static String render(Served served, List<String> rows, List<String> failures, int step) {
        var rowsShown = Math.max(0, rows.size() - step);
        var failuresShown = Math.min(failures.size(), MAX_FAILURES) - Math.max(0, step - rows.size());

        return head(served) + segment(failureSegment(served, failures, failuresShown)) + segment(rowSegment(rows,
                                                                                                            rowsShown)) + segment(cutLog(served));
    }

    /// #583: the run failed tests and its log lost its beginning, so what those tests printed is read from the reports.
    private static String cutLog(Served served) {
        return served.record()
                     .filter(BriefLine::failedTests)
                     .flatMap(Stored::archive)
                     .flatMap(Archive::cuts)
                     .filter(cuts -> cuts.stream()
                                         .anyMatch(cut -> cut.member()
                                                             .filter(LOG::equals)
                                                             .isPresent()))
                     .flatMap(_ -> served.id())
                     .map(id -> "log cut, read " + LogVerb.failedCommand(cut(id, MAX_FIELD)))
                     .or("");
    }

    private static boolean failedTests(Stored stored) {
        return stored.summary()
                     .flatMap(Summary::failuresTotal)
                     .or(0) > 0;
    }

    /// The tests that failed in the run this re-book replaces: at most `shown` names, and how many more.
    private static String failedBefore(Served served, int shown) {
        var names = served.failedBefore().or(List.of());
        var listed = names.stream().limit(shown).map(BriefLine::shortName).toList();
        var rest = Math.max(names.size(),
                            served.failedBeforeTotal().or(0)) - listed.size();

        return names.isEmpty()
               ? ""
               : "failed in the replaced run: " + String.join(", ",
                                                              Stream.concat(listed.stream(),
                                                                            rest > 0
                                                                            ? Stream.of(listed.isEmpty()
                                                                                        ? rest + " tests"
                                                                                        : "+" + rest + " more")
                                                                            : Stream.<String> empty())
                                                                    .toList());
    }

    /// `Class#method` of a test's full name: with its package a name is longer than one field, and the cut would take the method.
    private static String shortName(String test) {
        var hash = test.indexOf('#');

        return hash < 0
               ? cut(test, MAX_FIELD)
               : cut(simpleName(test.substring(0, hash)), MAX_FIELD) + "#" + cut(test.substring(hash + 1), MAX_FIELD);
    }

    private static String segment(String text) {
        return text.isEmpty()
               ? ""
               : " | " + text;
    }

    private static String head(Served served) {
        var id = field(served.id(), "?") + served.original()
                                                 .map(original -> " (re-book of " + cut(original, MAX_FIELD) + ")")
                                                 .or("");
        var state = field(served.state(), "?");

        return served.record()
                     .isPresent() || served.verdict()
                                           .isPresent()
               ? id
                + " " + state + served.verdict()
                                      .map(v -> " " + verdictText(cut(v, MAX_FIELD),
                                                                  served.cause()))
                                      .or("") + result(served) + windowNote(served) + booked(served)
               : id
                + " " + state + served.lane()
                                      .map(lane -> " lane=" + cut(lane, MAX_FIELD))
                                      .or("") + served.submittedAt()
                                                      .map(at -> " submitted " + cut(at, MAX_FIELD))
                                                      .or("") + booked(served);
    }

    /// #576: the controller serves `asked` only when the booking is not what was asked.
    private static String booked(Served served) {
        return Option.all(served.budget(),
                          served.asked())
                     .map((budget, asked) -> " booked " + gib(budget) + " of " + gib(asked) + " GiB asked")
                     .or("");
    }

    private static String gib(long bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / (double)(1L << 30));
    }

    /// The verdict as printed, and the cause after it unless the printed text already shows it.
    private static String verdictText(String shown, Option<String> cause) {
        return shown + causeSuffix(shown, cause);
    }

    private static String causeSuffix(String verdict, Option<String> cause) {
        return cause.filter(text -> !text.isEmpty()
                                    && !text.equals("none")
                                    && !verdict.contains("(" + text + ")"))
                    .map(text -> "(" + cut(text, MAX_FIELD) + ")")
                    .or("");
    }

    /// #550: a script reports no tests, so its zero counts are not printed: they would read as a run that tested nothing. Its exit code is its whole result.
    private static String result(Served served) {
        return served.spec()
                     .flatMap(Asked::kind)
                     .filter(JobKind.SCRIPT.text()::equals)
                     .map(_ -> failedExit(served) + " (script: no test counts expected)")
                     .or(() -> counts(served));
    }

    /// #577: a kill inside the run is named with its window beside whatever verdict stands, a failed test included; a run whose kernel counters could not be read says that nobody could look for one.
    private static String windowNote(Served served) {
        return served.record()
                     .flatMap(stored -> killNote(stored).orElse(() -> unreadableNote(stored)))
                     .or("");
    }

    private static Option<String> killNote(Stored stored) {
        return stored.deltas()
                     .flatMap(Deltas::ownOomKill)
                     .filter(kills -> kills > 0)
                     .map(kills -> " (memory kills inside: " + kills + ", window " + field(stored.window(),
                                                                                           "?") + ")");
    }

    private static Option<String> unreadableNote(Stored stored) {
        return stored.window()
                     .filter(WindowKills.UNREADABLE.text()::equals)
                     .map(_ -> " (window unreadable)");
    }

    /// The exit code of a run that ended with one other than 0; nothing for a pass, or for a run that never exited (a timeout, a lost host).
    private static String failedExit(Served served) {
        return served.record()
                     .flatMap(Stored::rc)
                     .filter(rc -> rc != 0)
                     .map(rc -> " exit " + rc)
                     .or("");
    }

    private static String counts(Served served) {
        return served.record()
                     .flatMap(Stored::counts)
                     .map(counts -> plugin(" sf ",
                                           counts.surefire()) + plugin(" fs ",
                                                                       counts.failsafe()))
                     .or("");
    }

    private static String plugin(String label, Option<Plugin> plugin) {
        return plugin.map(p -> label + p.testcases()
                                        .or(0) + "/" + p.failed()
                                                        .or(0) + "/" + p.skipped()
                                                                        .or(0))
                     .or("");
    }

    private static List<String> failuresOf(Served served) {
        return served.record()
                     .flatMap(Stored::summary)
                     .flatMap(Summary::failureDetails)
                     .or(List.of())
                     .stream()
                     .filter(Objects::nonNull)
                     .map(BriefLine::failure)
                     .toList();
    }

    private static String failure(Failure failure) {
        var name = cut(simpleName(failure.className().or("?")),
                       MAX_FIELD) + "#" + field(failure.method(), "?");
        var message = cut(firstLine(failure.message().or("")),
                          MAX_MESSAGE);

        return message.isEmpty()
               ? name
               : name + ": " + message;
    }

    private static String simpleName(String className) {
        return className.substring(className.lastIndexOf('.') + 1);
    }

    private static String firstLine(String message) {
        return message.lines()
                      .findFirst()
                      .orElse("")
                      .strip();
    }

    private static String field(Option<String> value, String missing) {
        return cut(value.or(missing), MAX_FIELD);
    }

    /// At most `max` characters (code points, never bytes), then an ellipsis.
    private static String cut(String text, int max) {
        return text.codePointCount(0, text.length()) <= max
               ? text
               : text.substring(0, text.offsetByCodePoints(0, max)) + ELLIPSIS;
    }

    private static String failureSegment(Served served, List<String> failures, int shown) {
        var total = Math.max(failures.size(),
                             served.record().flatMap(Stored::summary).flatMap(Summary::failuresTotal).or(0));
        var listed = failures.subList(0, Math.max(0, shown));
        var rest = total - listed.size();

        return String.join("; ",
                           Stream.concat(listed.stream(),
                                         rest > 0
                                         ? Stream.of("+" + rest + " more")
                                         : Stream.<String> empty())
                                 .toList());
    }

    private static List<String> rowsOf(Served served) {
        return served.record()
                     .flatMap(Stored::mutate)
                     .flatMap(Mutate::rows)
                     .or(Map.of())
                     .entrySet()
                     .stream()
                     .sorted(Map.Entry.comparingByKey())
                     .map(row -> row.getKey() + "=" + row.getValue() + killersOf(served,
                                                                                 row.getKey()))
                     .toList();
    }

    /// #539: a row's killers as `[A#t,B#u]` right after its outcome, nothing when it has none (a survivor, a no-verdict row, an older record).
    private static String killersOf(Served served, String id) {
        var killers = served.record()
                            .flatMap(Stored::mutate)
                            .flatMap(Mutate::killers)
                            .or(Map.of())
                            .getOrDefault(id,
                                          List.of());

        return killers.isEmpty()
               ? ""
               : "[" + String.join(",", killers) + "]";
    }

    private static String rowSegment(List<String> rows, int shown) {
        return rows.isEmpty()
               ? ""
               : "mut" + (shown > 0
                          ? " " + String.join(" ", rows.subList(0, shown))
                          : "") + (shown < rows.size()
                                   ? " +" + (rows.size() - shown) + " rows"
                                   : "");
    }

    /// The members of the served ticket this line reads; the mapper ignores every other member, and a missing one is `none`.
    record Served(Option<String> id,
                  Option<String> original,
                  Option<String> state,
                  Option<String> lane,
                  Option<String> submittedAt,
                  Option<String> verdict,
                  Option<String> cause,
                  Option<Long> budget,
                  Option<Long> asked,
                  Option<Asked> spec,
                  Option<Stored> record,
                  Option<List<String>> failedBefore,
                  Option<Integer> failedBeforeTotal) {}

    record Asked(Option<String> kind) {}

    record Stored(Option<Integer> rc,
                  Option<String> window,
                  Option<Deltas> deltas,
                  Option<Counts> counts,
                  Option<Summary> summary,
                  Option<Mutate> mutate,
                  Option<Archive> archive) {}

    record Archive(Option<List<Cut>> cuts) {}

    record Cut(Option<String> member) {}

    record Deltas(Option<Long> ownOomKill) {}

    record Counts(Option<Plugin> surefire, Option<Plugin> failsafe) {}

    record Plugin(Option<Integer> testcases, Option<Integer> failed, Option<Integer> skipped) {}

    record Summary(Option<List<Failure>> failureDetails, Option<Integer> failuresTotal) {}

    record Failure(Option<String> className, Option<String> method, Option<String> message) {}

    record Mutate(Option<Map<String, String>> rows, Option<Map<String, List<String>>> killers) {}

    record unused() implements BriefLine {}
}
