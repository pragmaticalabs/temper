package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;
import java.util.Map;

import org.pragmatica.temper.v2.protocol.check.Components;


/// What ONE mutant's own build produced (MU3's credit rule reads nothing else): its exit code, the testcases per test class
/// that ran in it (class names as the reports spell them) and its failing `<classname>#<name>`. The adapter that builds it
/// moves the previous mutant's reports aside first (D1294), so a stale class cannot appear here. Marked guess: S4's report scan
/// feeds this through one adapter once it lands; WP2 owns the shape only.
public record OwnRun(int exitCode, Map<String, Integer> testcasesByClass, List<String> failures, boolean compileError) {
    public OwnRun(int exitCode, Map<String, Integer> testcasesByClass, List<String> failures, boolean compileError) {
        this.exitCode = exitCode;
        this.testcasesByClass = Map.copyOf(testcasesByClass);
        this.failures = List.copyOf(failures);
        this.compileError = compileError;
        Components.nonNull(this);
    }

    public static OwnRun ownRun(int exitCode,
                                Map<String, Integer> testcasesByClass,
                                List<String> failures,
                                boolean compileError) {
        return new OwnRun(exitCode, testcasesByClass, failures, compileError);
    }

    boolean built() {
        return exitCode == 0;
    }
}
