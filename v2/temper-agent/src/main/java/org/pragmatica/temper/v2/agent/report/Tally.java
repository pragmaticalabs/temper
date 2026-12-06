package org.pragmatica.temper.v2.agent.report;

import java.util.ArrayList;
import java.util.List;

import org.pragmatica.temper.v2.agent.mutate.TestId;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Counts.PluginCount;
import org.pragmatica.temper.v2.protocol.record.Summary;


/// What the reports of one tree say: the counts (VR2), every failing test as a `TestId` in report-path order, and the text of
/// the first failure. Marked guess (G12): a failure is named by the two attributes verbatim, so it is unique across packages.
public record Tally(Counts counts, List<TestId> failures, String firstError) {
    public Tally(Counts counts, List<TestId> failures, String firstError) {
        this.counts = counts;
        this.failures = List.copyOf(failures);
        this.firstError = firstError;
        Components.nonNull(this);
    }

    public static Tally tally(Counts counts, List<TestId> failures, String firstError) {
        return new Tally(counts, failures, firstError);
    }

    public static Tally none() {
        return tally(Counts.none(), List.of(), "");
    }

    /// This tally followed by the other: counts add per plugin, failures concatenate, the first error is this one's when it has one.
    public Tally plus(Tally other) {
        var merged = new ArrayList<>(failures);

        merged.addAll(other.failures);

        return tally(Counts.counts(sum(counts.surefire(), other.counts.surefire()),
                                   sum(counts.failsafe(), other.counts.failsafe())),
                     merged,
                     firstError.isEmpty()
                     ? other.firstError
                     : firstError);
    }

    public Summary summary() {
        return Summary.summary(failures.stream().map(TestId::text).toList(),
                               firstError);
    }

    private static PluginCount sum(PluginCount left, PluginCount right) {
        return PluginCount.pluginCount(left.testcases() + right.testcases(),
                                       left.failed() + right.failed());
    }
}
