package org.pragmatica.temper.v2.protocol.record;

import java.util.Map;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The counts (VR2): the `<testcase>` elements of `surefire-reports/TEST-*.xml` and `failsafe-reports/TEST-*.xml`, per
/// plugin; never the `tests=` attribute. `failed` counts the testcases that failed or errored and `skipped` those that skipped themselves (#414).
public record Counts(PluginCount surefire, PluginCount failsafe) {
    public Counts(PluginCount surefire, PluginCount failsafe) {
        this.surefire = surefire;
        this.failsafe = failsafe;
        Components.nonNull(this);
    }

    public static Counts counts(PluginCount surefire, PluginCount failsafe) {
        return new Counts(surefire, failsafe);
    }

    public static Counts none() {
        return counts(PluginCount.pluginCount(0, 0), PluginCount.pluginCount(0, 0));
    }

    public int testcases() {
        return surefire.testcases() + failsafe.testcases();
    }

    public int failed() {
        return surefire.failed() + failsafe.failed();
    }

    public int skipped() {
        return surefire.skipped() + failsafe.skipped();
    }

    /// The testcases that were not skipped: what the selection actually ran. Zero with testcases present means every one of them
    /// skipped itself (#414: a container IT whose assumption on docker fails reports `<skipped>`), which is no run.
    public int ran() {
        return testcases() - skipped();
    }

    /// One plugin's testcase count, how many of them failed or errored, and how many were skipped.
    ///
    /// `0 <= failed`, `0 <= skipped` and `failed + skipped <= testcases`, on every way in (a testcase is failed, skipped or neither).
    /// `skipped` is absent from records an older agent sealed; it reads as `0` there. The factory returns the value (the counting
    /// code feeds it figures that hold by construction), so a violation is the constructor's exception, a typed failure on a JSON read.
    public record PluginCount(int testcases, int failed, int skipped) {
        private static final Cause OUT_OF_BOUNDS = Causes.cause("A plugin count needs 0 <= failed, 0 <= skipped and failed + skipped <= testcases");

        public PluginCount {
            testcases = bounded(testcases, failed, skipped).unwrap();
        }

        public static PluginCount pluginCount(int testcases, int failed, int skipped) {
            return new PluginCount(testcases, failed, skipped);
        }

        /// A count with nothing skipped.
        public static PluginCount pluginCount(int testcases, int failed) {
            return pluginCount(testcases, failed, 0);
        }

        /// The wire read: the three figures by name. `skipped` is absent from records an older agent sealed and reads as `0`; a missing `testcases` or `failed` reads as `-1`,
        /// which the type refuses like any other out-of-bounds figure. The JSON mapper reaches it through `WireMixins.PluginCountMixin`.
        public static PluginCount fromWire(Map<String, Integer> figures) {
            return pluginCount(figures.getOrDefault("testcases", -1),
                               figures.getOrDefault("failed", -1),
                               figures.getOrDefault("skipped", 0));
        }

        private static Result<Integer> bounded(int testcases, int failed, int skipped) {
            return Verify.ensure(failed, Verify.Is::nonNegative, OUT_OF_BOUNDS)
                         .flatMap(_ -> Verify.ensure(skipped, Verify.Is::nonNegative, OUT_OF_BOUNDS))
                         .filter(OUT_OF_BOUNDS,
                                 _ -> (long) failed + skipped <= testcases)
                         .map(_ -> testcases);
        }
    }
}
