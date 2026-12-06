package org.pragmatica.temper.v2.agent.report;

import java.util.ArrayList;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.mutate.TestId;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Counts.PluginCount;


/// The reading of ONE report file, fed the file's elements in document order by whoever parses the XML: a `<testcase>` is a
/// testcase (never the `tests=` attribute), a `<failure>` or `<error>` inside it makes it failed, and the first failure's text
/// is kept. State is private and mutable by design: a file of ten thousand testcases is one pass, not ten thousand copies.
public final class ReportScan {
    /// Enough characters that the 4 KiB cut of the first error always falls inside the kept text, so a cut never leaves half a line.
    static final int ERROR_CHARS = 8192;

    private final List<TestId> failures = new ArrayList<>();
    private final StringBuilder text = new StringBuilder();
    private String classname = "";
    private String name = "";
    private String message = "";
    private String firstError = "";
    private int testcases;
    private boolean failedNow;
    private boolean capturing;

    private ReportScan() {}

    public static ReportScan reportScan() {
        return new ReportScan();
    }

    /// An element opened; `classname`, `name` and `message` are the element's attributes of those names ("" when it has none).
    public ReportScan start(String element, String classname, String name, String message) {
        return switch (element) {
            case "testcase" -> testcase(classname, name);
            case "failure", "error" -> failure(message);
            default -> this;
        };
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
            firstError = text.toString().isBlank()
                         ? message
                         : text.toString();
        }

        return this;
    }

    /// The file's tally, as the plugin whose directory it was found in.
    public Tally tally(boolean surefire) {
        var count = PluginCount.pluginCount(testcases, failures.size());
        var none = PluginCount.pluginCount(0, 0);

        return Tally.tally(surefire
                           ? Counts.counts(count, none)
                           : Counts.counts(none, count),
                           failures,
                           firstError);
    }

    private ReportScan testcase(String classname, String name) {
        testcases++;
        this.classname = classname;
        this.name = name;
        failedNow = false;

        return this;
    }

    private ReportScan failure(String message) {
        if (!failedNow) {
            failedNow = true;
            failures.add(TestId.testId(classname, Option.some(name)));
            capturing = failures.size() == 1;
            this.message = message;
            text.setLength(0);
        }

        return this;
    }
}
