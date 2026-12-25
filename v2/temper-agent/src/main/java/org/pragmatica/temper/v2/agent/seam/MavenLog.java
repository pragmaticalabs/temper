package org.pragmatica.temper.v2.agent.seam;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.ModuleCount;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;


/// The ONE agent-side reader of a Maven log, for "why did the build fail before (or without) a test report" (#460, #438): the failed goal and module (Maven's `Failed to execute goal ... on project X` line), the first compiler
/// error line (`/path/File.java:[l,c] ...`) and the first unresolved coordinate (`Could not find artifact`, `Plugin ... could not be resolved`). The build leg (`ReportFindings.findings` for what the summary quotes, `cause` for
/// exits 6 and 9) and the mutate leg (`cause` for exit 16, read from `mutate.log`) both read through `read`; there is no second scan. Labels only: no verdict, cause class or exit code reads from here.
///
/// The outer build's report is the log from its LAST `Reactor Summary` or `BUILD SUCCESS|FAILURE` line (a nested Maven printed by a test comes earlier, and a single-module build prints no summary but still its `BUILD` line). In that tail
/// a resolution failure is any `[ERROR]` line naming one. Before the tail only Maven's own failed-goal line counts (`[ERROR] Failed to execute goal ... Could not resolve ...`): a bare line there is a test's or a nested build's
/// text, and a test that prints the phrase must never read as an unresolved artifact (v456a rows 1 and 4). A log with no `BUILD` line (a killed build) is all tail.
///
/// A second, separate question of the same log (#484): did a JVM run out of memory (`jvmOome`)? It is asked of the WHOLE log, line by line (`HostAdapters.anyLineNoFollow`), never of the tail `read` takes: javac's in-process
/// `OutOfMemoryError` is printed far before the last `Reactor Summary`, and after the summary Maven says only `Compilation failure` (tickets xtp6i7fkwwh7, 4ipdkfks3ng6, ofhuzua7qu0x, 541lcsmw17lz, grg3iappstym). Unlike `read`'s labels, its answer is read by the verdict: the cause's leading reason `oom-jvm` makes the ticket `FAILED(oom)` (`VerdictRules` rule 4).
///
/// This file is a parser of host text: it is one of the homes `HostReadGateTest` allows (MARKED GUESS, CTO to settle: a new home beside `HostText`, `Grammar` and `UnitProperties`, because the log is free text no `Grammar` form describes).
public sealed interface MavenLog {
    /// The text served after the coordinate; the same sentence for a build and a mutate control.
    String SERVED = "artifact unresolved: missing host seed OR the change names an artifact that does not exist";
    int FALLBACK_LENGTH = 160;
    Pattern TAIL_START = Pattern.compile("^\\[[A-Z]+\\] (Reactor Summary|BUILD (SUCCESS|FAILURE))");
    Pattern GOAL_LINE = Pattern.compile("^\\[ERROR\\] Failed to execute goal ");

    Pattern FAILED_GOAL = Pattern.compile("^\\[ERROR\\] (Failed to execute goal (?:(\\S+) \\([^)]*\\) )?on project ([^\\s:]+):.*)$");

    /// What a failed goal is called when Maven's line names none (a dependency resolution failure reads `Failed to execute goal on project X: Could not resolve dependencies`).
    String RESOLUTION = "resolve-dependencies";
    Pattern COMPILER = Pattern.compile("^\\[ERROR\\] (\\S+\\.java:\\[\\d+,\\d+\\] .*)$");
    Pattern ERROR_LINE = Pattern.compile("^\\[ERROR\\] (.*)$");
    Pattern HIT = Pattern.compile("could not be resolved|Could not find artifact");
    Pattern ARTIFACT = Pattern.compile("Could not find artifact (\\S+)");

    /// #484 (CTO ruling): the JVM's own message at the END of a line (`\z`, after the scanner stripped one trailing `\r`), never the bare class name: a test that throws `new OutOfMemoryError("continueOn test: fatal")` and a logger that
    /// prints it must not seal a build `oom` (tickets h5justctgcx9, vnk22t9zxows), and neither must a message that merely starts with a JVM one (`Java heap space (test)`). `unable to create native thread` is not a heap or metaspace limit and is left out.
    Pattern JVM_OOME = Pattern.compile("java\\.lang\\.OutOfMemoryError: (Java heap space|GC overhead limit exceeded|Metaspace|Compressed class space|Requested array size exceeds VM limit)\\z");

    /// Maven's own report of an OutOfMemoryError in Maven's JVM (`[ERROR] Java heap space -> [Help 1]`): the whole line.
    Pattern MAVEN_OOME = Pattern.compile("^\\[ERROR\\] Java heap space -> \\[Help 1\\]\\z");
    /// The longest line `jvmOome` is asked of: a JVM message line is far shorter, and a longer line is skipped whole (`HostAdapters.anyLineNoFollow`), so the scan holds at most this much of a log at a time.
    int OOME_LINE_LIMIT = 8192;

    /// The leading reason a build or control that ended on a JVM `OutOfMemoryError` carries (`TicketCause.OOM_JVM`), and what follows it.
    String OOM_JVM_SERVED = "a JVM ran out of memory: OutOfMemoryError in the build log (a heap or metaspace limit of the JVM, not a test result)";

    /// #538 (C-T538, MARKED GUESS: the cause name `deps-transfer`): Maven's `Could not transfer artifact <coordinate> from/to <repo> (<url>): <reason>` whose reason holds a transport signature: a body cut short, a reset, a timeout, a checksum that failed, a repository that refuses for now (#608: 429, 500, 502, 503, 504). Any other transfer reason
    /// (a 403, a 404, a 501) has no signature and stays as it was; "Could not find artifact" is not a transfer line and stays `deps-unresolved`.
    Pattern TRANSFER = Pattern.compile("Could not transfer artifact (\\S+) from/to .*?(Premature end of Content-Length delimited message body|Connection reset|Read timed out|Checksum validation failed|status code: (?:429|500|502|503|504)\\b)");

    /// The text served after the coordinate and the signature: infrastructure, retryable, not a statement about the change.
    String TRANSFER_SERVED = "a download failed in transit (a transport fault of the host's network or the repository, not the change)";

    Pattern PLUGIN = Pattern.compile("Plugin (\\S+) or one of its dependencies could not be resolved");

    /// What a log says. `failure` is the failed goal's report line with the goal and the module it names; `compiler` is the first compiler error line; `coordinate` is the first unresolved coordinate.
    /// `transfer` is the first transfer failure with a transport signature, as `<coordinate>; <signature>`.
    record Reading(Option<Failure> failure,
                   Option<String> compiler,
                   Option<String> coordinate,
                   Option<String> transfer) {
        public static Reading reading(Option<Failure> failure,
                                      Option<String> compiler,
                                      Option<String> coordinate,
                                      Option<String> transfer) {
            return new Reading(failure, compiler, coordinate, transfer);
        }

        /// What a summary quotes as its first error: the failed goal's line, then the first compiler error line when there is one; none when no goal failed.
        public Option<String> firstError() {
            return failure.map(failed -> compiler.map(line -> failed.text() + "\n" + line)
                                                 .or(failed.text()));
        }

        /// The summary's module row for the failed module: no testcases, the goal where a report row names its plugin.
        public Option<ModuleCount> failedModule() {
            return failure.map(failed -> ModuleCount.moduleCount(failed.module(), failed.goal(), 0, 0, 0));
        }

        /// The cause `deps-unresolved; <first coordinate>; <served text>`, none when the log names no resolution failure. It never says infra: the log cannot tell a missing host seed from a change that names an artifact that does not exist.
        /// #538: a transfer failure with a transport signature leads instead, `deps-transfer; <coordinate>; <signature>; <served text>`: Maven prints a plugin or dependency that could not be fetched as "could not be resolved" too, and the signature says it was the transport.
        public Option<String> depsCause() {
            return transfer.map(found -> TicketCause.DEPS_TRANSFER.text() + "; " + found + "; " + TRANSFER_SERVED)
                           .orElse(() -> coordinate.map(found -> TicketCause.DEPS_UNRESOLVED.text()
                                                                + "; " + found
                                                                + "; " + SERVED));
        }
    }

    /// `text` is the line after `[ERROR] `, `goal` the plugin goal coordinate, `module` the project it failed on.
    record Failure(String text, String goal, String module) {
        public static Failure failure(String text, String goal, String module) {
            return new Failure(text, goal, module);
        }
    }

    /// One line of a log: is it a JVM's own `OutOfMemoryError` message (`JVM_OOME`) or Maven's report of one (`MAVEN_OOME`)?
    static boolean jvmOome(String line) {
        return JVM_OOME.matcher(line).find() || MAVEN_OOME.matcher(line).find();
    }

    static Reading read(String log) {
        var lines = log.replace("\r", "").lines().toList();
        var start = tailStart(lines);
        var before = lines.subList(0, start);
        var tail = lines.subList(start, lines.size());

        return Reading.reading(failure(tail),
                               first(tail, COMPILER),
                               coordinate(resolutionLines(before, tail)),
                               transfer(errorLines(before, tail)));
    }

    private static int tailStart(List<String> lines) {
        return IntStream.range(0,
                               lines.size())
                        .filter(at -> TAIL_START.matcher(lines.get(at)).find())
                        .reduce((_, last) -> last)
                        .orElse(0);
    }

    private static Option<Failure> failure(List<String> tail) {
        return Option.from(tail.stream()
                               .map(FAILED_GOAL::matcher)
                               .filter(Matcher::find)
                               .map(found -> Failure.failure(found.group(1),
                                                             Option.option(found.group(2)).or(RESOLUTION),
                                                             found.group(3)))
                               .findFirst());
    }

    private static Option<String> first(List<String> lines, Pattern pattern) {
        return Option.from(lines.stream()
                                .map(pattern::matcher)
                                .filter(Matcher::find)
                                .map(found -> found.group(1))
                                .findFirst());
    }

    private static List<String> errorLines(List<String> before, List<String> tail) {
        return Stream.concat(before.stream().filter(line -> GOAL_LINE.matcher(line).find()),
                             tail.stream())
                     .map(ERROR_LINE::matcher)
                     .filter(Matcher::find)
                     .map(found -> found.group(1))
                     .toList();
    }

    private static List<String> resolutionLines(List<String> before, List<String> tail) {
        return errorLines(before, tail).stream()
                         .filter(line -> HIT.matcher(line).find())
                         .toList();
    }

    private static Option<String> transfer(List<String> errors) {
        return Option.from(errors.stream()
                                 .map(TRANSFER::matcher)
                                 .filter(Matcher::find)
                                 .map(found -> found.group(1) + "; " + found.group(2))
                                 .findFirst());
    }

    private static Option<String> coordinate(List<String> hits) {
        return hits.isEmpty()
               ? Option.none()
               : Option.some(first(hits, ARTIFACT).orElse(() -> first(hits, PLUGIN)).or(() -> clipped(hits.getFirst())));
    }

    private static String clipped(String line) {
        var trimmed = line.strip();

        return trimmed.length() > FALLBACK_LENGTH
               ? trimmed.substring(0, FALLBACK_LENGTH)
               : trimmed;
    }

    record unused() implements MavenLog {}
}
