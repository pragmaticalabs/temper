package org.pragmatica.temper.v2.protocol.record;

/// The counts (VR2): the `<testcase>` elements of `surefire-reports/TEST-*.xml` and `failsafe-reports/TEST-*.xml`, per
/// plugin; never the `tests=` attribute. `failed` counts the testcases that failed or errored.
public record Counts(PluginCount surefire, PluginCount failsafe) {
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
    public record PluginCount(int testcases, int failed) {
        public static PluginCount pluginCount(int testcases, int failed) {
            return new PluginCount(testcases, failed);
        }
    }
}
