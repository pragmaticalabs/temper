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
    Pattern PLUGIN = Pattern.compile("Plugin (\\S+) or one of its dependencies could not be resolved");

    /// What a log says. `failure` is the failed goal's report line with the goal and the module it names; `compiler` is the first compiler error line; `coordinate` is the first unresolved coordinate.
    record Reading(Option<Failure> failure, Option<String> compiler, Option<String> coordinate) {
        public static Reading reading(Option<Failure> failure, Option<String> compiler, Option<String> coordinate) {
            return new Reading(failure, compiler, coordinate);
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
        public Option<String> depsCause() {
            return coordinate.map(found -> TicketCause.DEPS_UNRESOLVED.text() + "; " + found + "; " + SERVED);
        }
    }

    /// `text` is the line after `[ERROR] `, `goal` the plugin goal coordinate, `module` the project it failed on.
    record Failure(String text, String goal, String module) {
        public static Failure failure(String text, String goal, String module) {
            return new Failure(text, goal, module);
        }
    }

    static Reading read(String log) {
        var lines = log.replace("\r", "").lines().toList();
        var start = tailStart(lines);
        var before = lines.subList(0, start);
        var tail = lines.subList(start, lines.size());

        return Reading.reading(failure(tail), first(tail, COMPILER), coordinate(resolutionLines(before, tail)));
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
                               .reduce((_, last) -> last));
    }

    private static Option<String> first(List<String> lines, Pattern pattern) {
        return Option.from(lines.stream()
                                .map(pattern::matcher)
                                .filter(Matcher::find)
                                .map(found -> found.group(1))
                                .reduce((_, last) -> last));
    }

    private static List<String> resolutionLines(List<String> before, List<String> tail) {
        return Stream.concat(before.stream().filter(line -> GOAL_LINE.matcher(line).find()),
                             tail.stream())
                     .map(ERROR_LINE::matcher)
                     .filter(Matcher::find)
                     .map(found -> found.group(1))
                     .filter(line -> HIT.matcher(line).find())
                     .toList();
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
