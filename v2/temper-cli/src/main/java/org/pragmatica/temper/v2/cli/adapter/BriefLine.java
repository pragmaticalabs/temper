package org.pragmatica.temper.v2.cli.adapter;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;


/// `temper show <id> --brief`: the served ticket body as ONE line of at most 600 characters (C-BUILDS-1221 T5). The CLI reads the
/// verdict and cause the controller served and prints them; it derives nothing (S5:55). MARKED GUESSES: a cause is appended only
/// when it is served, is not `none` and is not already the argument of the verdict text; failures are joined by `; ` and rows by a space;
/// rows are listed in id order.
public sealed interface BriefLine {
    int MAX_LINE = 600;
    int MAX_MESSAGE = 120;
    int MAX_FAILURES = 3;
    String ELLIPSIS = "…";

    static Result<String> brief(String body) {
        return ProtocolJson.mapper()
                           .readString(body, Served.class)
                           .mapError(cause -> ReadFailure.Protocol.protocol("ticket body",
                                                                            cause.message()))
                           .map(BriefLine::line);
    }

    /// The first candidate that fits: rows give way first (to none), then failure entries, both from the end.
    private static String line(Served served) {
        var rows = rowsOf(served);
        var failures = failuresOf(served);
        var steps = rows.size() + Math.min(failures.size(), MAX_FAILURES);

        return IntStream.rangeClosed(0, steps)
                        .mapToObj(step -> render(served, rows, failures, step))
                        .filter(candidate -> candidate.length() <= MAX_LINE)
                        .findFirst()
                        .orElseGet(() -> render(served, rows, failures, steps));
    }

    private static String render(Served served, List<String> rows, List<String> failures, int step) {
        var rowsShown = Math.max(0, rows.size() - step);
        var failuresShown = Math.min(failures.size(), MAX_FAILURES) - Math.max(0, step - rows.size());

        return head(served) + segment(failureSegment(served, failures, failuresShown)) + segment(rowSegment(rows,
                                                                                                            rowsShown));
    }

    private static String segment(String text) {
        return text.isEmpty()
               ? ""
               : " | " + text;
    }

    private static String head(Served served) {
        var id = served.id().or("?");
        var state = served.state().or("?");

        return served.record()
                     .isPresent() || served.verdict()
                                           .isPresent()
               ? id
                + " " + state + served.verdict()
                                      .map(v -> " " + v + causeSuffix(v,
                                                                      served.cause()))
                                      .or("") + counts(served)
               : id + " " + state + " lane=" + served.lane()
                                                     .or("?") + " submitted " + served.submittedAt()
                                                                                      .or("?");
    }

    private static String causeSuffix(String verdict, Option<String> cause) {
        return cause.filter(text -> !text.isEmpty()
                                    && !text.equals("none")
                                    && !verdict.contains("(" + text + ")"))
                    .map(text -> "(" + text + ")")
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
                     .map(BriefLine::failure)
                     .toList();
    }

    private static String failure(Failure failure) {
        var name = simpleName(failure.className().or("?")) + "#" + failure.method().or("?");
        var message = cut(firstLine(failure.message().or("")));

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

    /// At most `MAX_MESSAGE` characters (code points, never bytes), then an ellipsis.
    private static String cut(String text) {
        return text.codePointCount(0, text.length()) <= MAX_MESSAGE
               ? text
               : text.substring(0, text.offsetByCodePoints(0, MAX_MESSAGE)) + ELLIPSIS;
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
                     .map(row -> row.getKey() + "=" + row.getValue())
                     .toList();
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
                  Option<String> state,
                  Option<String> lane,
                  Option<String> submittedAt,
                  Option<String> verdict,
                  Option<String> cause,
                  Option<Stored> record) {}

    record Stored(Option<Counts> counts, Option<Summary> summary, Option<Mutate> mutate) {}

    record Counts(Option<Plugin> surefire, Option<Plugin> failsafe) {}

    record Plugin(Option<Integer> testcases, Option<Integer> failed, Option<Integer> skipped) {}

    record Summary(Option<List<Failure>> failureDetails, Option<Integer> failuresTotal) {}

    record Failure(Option<String> className, Option<String> method, Option<String> message) {}

    record Mutate(Option<Map<String, String>> rows) {}

    record unused() implements BriefLine {}
}
