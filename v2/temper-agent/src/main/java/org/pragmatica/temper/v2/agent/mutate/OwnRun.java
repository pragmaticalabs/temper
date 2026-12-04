package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;
import java.util.Map;


public record OwnRun(int exitCode, Map<String, Integer> testcasesByClass, List<String> failures, boolean compileError) {
    public static OwnRun ownRun(int exitCode,
                                Map<String, Integer> testcasesByClass,
                                List<String> failures,
                                boolean compileError) {
        return new OwnRun(exitCode, testcasesByClass, failures, compileError);
    }
}
