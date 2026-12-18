package org.pragmatica.temper.v2.agent.report;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.temper.v2.agent.mutate.TestId;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Counts.PluginCount;
import org.pragmatica.temper.v2.protocol.record.FailureDetail;
import org.pragmatica.temper.v2.protocol.record.ModuleCount;
import org.pragmatica.temper.v2.protocol.record.Summary;


/// What the reports of one tree say: the counts (VR2), every failing test as a `TestId` in report-path order, and the text of
/// the first failure. Marked guess (G12): a failure is named by the two attributes verbatim, so it is unique across packages.
/// C-PARITY: also the per-module rows (testcases, failed, skipped per module and plugin) and the details (class, method, message) of the first 50 failures, in the order of `failures`.
public record Tally(Counts counts,
                    List<TestId> failures,
                    String firstError,
                    List<ModuleCount> modules,
                    List<FailureDetail> details) {
    public Tally(Counts counts,
                 List<TestId> failures,
                 String firstError,
                 List<ModuleCount> modules,
                 List<FailureDetail> details) {
        this.counts = counts;
        this.failures = List.copyOf(failures);
        this.firstError = firstError;
        this.modules = List.copyOf(modules);
        this.details = List.copyOf(details);
        Components.nonNull(this);
    }

    public static Tally tally(Counts counts,
                              List<TestId> failures,
                              String firstError,
                              List<ModuleCount> modules,
                              List<FailureDetail> details) {
        return new Tally(counts, failures, firstError, modules, details);
    }

    public static Tally none() {
        return tally(Counts.none(), List.of(), "", List.of(), List.of());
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
                     : firstError,
                     rows(modules, other.modules),
                     Stream.concat(details.stream(), other.details.stream()).limit(Summary.MAX_FAILURES).toList());
    }

    public Summary summary() {
        return Summary.summary(failures.stream().map(TestId::text).toList(),
                               firstError,
                               modules,
                               details);
    }

    /// The rows of both, the counts of a module and plugin met twice (a `--repeat` kept the run's reports apart) added, sorted by module then plugin.
    private static List<ModuleCount> rows(List<ModuleCount> left, List<ModuleCount> right) {
        var merged = new HashMap<String, ModuleCount>();

        Stream.concat(left.stream(),
                      right.stream())
              .forEach(row -> merged.merge(row.module() + "|" + row.plugin(),
                                           row,
                                           Tally::added));

        return merged.values()
                     .stream()
                     .sorted(Comparator.comparing(ModuleCount::module).thenComparing(ModuleCount::plugin))
                     .toList();
    }

    private static ModuleCount added(ModuleCount left, ModuleCount right) {
        return ModuleCount.moduleCount(left.module(),
                                       left.plugin(),
                                       left.testcases() + right.testcases(),
                                       left.failed() + right.failed(),
                                       left.skipped() + right.skipped());
    }

    private static PluginCount sum(PluginCount left, PluginCount right) {
        return PluginCount.pluginCount(left.testcases() + right.testcases(),
                                       left.failed() + right.failed(),
                                       left.skipped() + right.skipped());
    }
}
