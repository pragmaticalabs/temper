package org.pragmatica.temper.v2.protocol.record;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The counts (VR2): the `<testcase>` elements of `surefire-reports/TEST-*.xml` and `failsafe-reports/TEST-*.xml`, per
/// plugin; never the `tests=` attribute. `failed` counts the testcases that failed or errored.
public record Counts(PluginCount surefire, PluginCount failsafe) {
    public Counts(PluginCount surefire, PluginCount failsafe) {
        this.surefire = surefire;
        this.failsafe = failsafe;
        Components.nonNull(this);
    }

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

    /// One plugin's testcase count and how many of them failed or errored.
    ///
    /// `0 <= failed <= testcases`, on every way in. The factory returns the value (the counting code feeds it figures that
    /// hold by construction), so a violation is the constructor's exception, a typed failure on a JSON read.
    public record PluginCount(int testcases, int failed) {
        private static final Cause OUT_OF_BOUNDS = Causes.cause("A plugin count needs 0 <= failed <= testcases");

        public PluginCount {
            testcases = bounded(testcases, failed).unwrap();
        }

        public static PluginCount pluginCount(int testcases, int failed) {
            return new PluginCount(testcases, failed);
        }

        private static Result<Integer> bounded(int testcases, int failed) {
            return Verify.ensure(failed, Verify.Is::nonNegative, OUT_OF_BOUNDS)
                         .filter(OUT_OF_BOUNDS, found -> found <= testcases)
                         .map(_ -> testcases);
        }
    }
}
