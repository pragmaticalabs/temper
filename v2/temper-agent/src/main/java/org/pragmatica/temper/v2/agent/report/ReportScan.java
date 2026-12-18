package org.pragmatica.temper.v2.agent.report;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.mutate.TestId;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Counts.PluginCount;
import org.pragmatica.temper.v2.protocol.record.FailureDetail;
import org.pragmatica.temper.v2.protocol.record.ModuleCount;
import org.pragmatica.temper.v2.protocol.record.Summary;


/// The reading of ONE report file, fed the file's elements in document order by whoever parses the XML, as v1's `ReportScan` reads it (C-V213-R1 item 2): a `<testcase>` is a testcase (never the `tests=` attribute); the FIRST of its direct
/// children `<failure>`, `<error>`, `<skipped>` decides it (a `<failure>` after a `<skipped>` is nothing); with none of them a direct `<rerunFailure>` or `<rerunError>` makes it failed (a test that failed on every rerun and left no
/// `<failure>`), a `<flakyFailure>` does not (it passed in the end). A testcase with no `classname` attribute takes the name of its enclosing `<testsuite>`, so no test id is `#name`. The first failure's text is kept. State is private and
/// mutable by design: a file of ten thousand testcases is one pass, not ten thousand copies. A testcase met again under the same `classname` and `name` is the same testcase written twice (surefire leaves the sets of an
/// `@Nested` class in the outer's one file, and a run that executed them more than once repeats them there, #342): it is counted once, its children are not read. KNOWN LIMIT (CTO ruling 2026-12-13, #342): two
/// distinct testcases with the same `classname` and `name` (dynamic tests that share a display name) merge into one. The count is a recorded
/// figure and no verdict reads its exact value (rule 5 reads only whether it is zero); a failure met only in a repeat is not read; under the
/// plugins' default failure handling (no testFailureIgnore) the run's non-zero exit still carries it.
public final class ReportScan {
    /// Enough characters that the 4 KiB cut of the first error always falls inside the kept text, so a cut never leaves half a line.
    static final int ERROR_CHARS = 8192;

    private final List<TestId> failures = new ArrayList<>();
    private final List<FailureDetail> details = new ArrayList<>();
    private final Deque<String> suites = new ArrayDeque<>();
    private final Set<TestId> seen = new HashSet<>();
    private final StringBuilder text = new StringBuilder();
    private String classname = "";
    private String name = "";
    private String message = "";
    private String firstError = "";
    private Option<String> rerun = Option.none();
    private int testcases;
    private int skipped;
    private int depth;
    private boolean inTestcase;
    private boolean repeated;
    private boolean decided;
    private boolean capturing;

    private ReportScan() {}

    public static ReportScan reportScan() {
        return new ReportScan();
    }

    /// An element opened; `classname`, `name` and `message` are the element's attributes of those names (`classname` none when the element has none, `name` and `message` "" when it has none).
    public ReportScan start(String element, Option<String> classname, String name, String message) {
        return inTestcase
               ? child(element, message)
               : outside(element, classname, name);
    }

    public ReportScan characters(String chunk) {
        if (capturing && text.length() < ERROR_CHARS) {
            text.append(chunk,
                        0,
                        Math.min(chunk.length(), ERROR_CHARS - text.length()));
        }

        return this;
    }

    public ReportScan end(String element) {
        if (capturing && ("failure".equals(element) || "error".equals(element))) {
            capturing = false;
            firstError = failures.size() == 1
                         ? (text.toString().isBlank()
                            ? message
                            : text.toString())
                         : firstError;
            detail(message.isBlank()
                   ? firstLine(text.toString())
                   : message);
        }

        return inTestcase
               ? closed(element)
               : endSuite(element);
    }

    /// The file's tally, as the plugin whose directory it was found in and the module (the workspace path of the module's directory) it belongs to.
    public Tally tally(boolean surefire, String module) {
        var count = PluginCount.pluginCount(testcases, failures.size(), skipped);
        var none = PluginCount.pluginCount(0, 0);

        return Tally.tally(surefire
                           ? Counts.counts(count, none)
                           : Counts.counts(none, count),
                           failures,
                           firstError,
                           List.of(ModuleCount.moduleCount(module,
                                                           surefire
                                                           ? "surefire"
                                                           : "failsafe",
                                                           testcases,
                                                           failures.size(),
                                                           skipped)),
                           details);
    }

    private void detail(String text) {
        if (details.size() < Summary.MAX_FAILURES) {
            details.add(FailureDetail.failureDetail(classname, name, text));
        }
    }

    private static String firstLine(String text) {
        return text.strip()
                   .codePoints()
                   .takeWhile(point -> point != '\n' && point != '\r')
                   .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                   .toString();
    }

    private ReportScan outside(String element, Option<String> classname, String name) {
        return switch (element) {
            case "testsuite" -> suite(name);
            case "testcase" -> testcase(classname.or(this::enclosingSuite), name);
            default -> this;
        };
    }

    private ReportScan suite(String name) {
        suites.push(name);

        return this;
    }

    private ReportScan endSuite(String element) {
        if ("testsuite".equals(element) && !suites.isEmpty()) {
            suites.pop();
        }

        return this;
    }

    private String enclosingSuite() {
        return Option.option(suites.peek()).or("");
    }

    private ReportScan testcase(String classname, String name) {
        repeated = !seen.add(TestId.testId(classname, Option.some(name)));
        testcases += repeated
                     ? 0
                     : 1;
        this.classname = classname;
        this.name = name;
        inTestcase = true;
        depth = 0;
        decided = false;
        rerun = Option.none();

        return this;
    }

    /// An element inside a testcase; only the testcase's direct children (depth 1) decide it.
    private ReportScan child(String element, String message) {
        depth++;

        return depth == 1
               ? direct(element, message)
               : this;
    }

    private ReportScan direct(String element, String message) {
        return repeated
               ? this
               : decide(element, message);
    }

    private ReportScan decide(String element, String message) {
        return switch (element) {
            case "failure", "error" -> failure(message);
            case "skipped" -> skipped();
            case "rerunFailure", "rerunError" -> rerunning(message);
            default -> this;
        };
    }

    private ReportScan skipped() {
        skipped += decided
                   ? 0
                   : 1;
        decided = true;

        return this;
    }

    private ReportScan rerunning(String message) {
        rerun = rerun.orElse(Option.some(message));

        return this;
    }

    private ReportScan closed(String element) {
        if (depth > 0) {
            depth--;

            return this;
        }

        inTestcase = false;

        return decided || rerun.isEmpty()
               ? this
               : rerunFailed(rerun.or(""));
    }

    private ReportScan failure(String message) {
        if (!decided) {
            decided = true;
            failures.add(testId());
            capturing = true;
            this.message = message;
            text.setLength(0);
        }

        return this;
    }

    /// A testcase that failed only in its reruns: failed, with the rerun's message as its text when it is the first failure.
    private ReportScan rerunFailed(String message) {
        decided = true;
        failures.add(testId());
        firstError = failures.size() == 1
                     ? message
                     : firstError;
        detail(message);

        return this;
    }

    private TestId testId() {
        return TestId.testId(classname, Option.some(name));
    }
}
