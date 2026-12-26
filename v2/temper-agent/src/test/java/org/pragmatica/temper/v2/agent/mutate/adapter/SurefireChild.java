package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Path;

/// The mutate program's report reader in a JVM of its own, under the heap the test gives it. Exit 0 with the counts and failures,
/// 3 when the read failed with a cause; an `OutOfMemoryError` is the JVM's own exit.
public final class SurefireChild {
    private SurefireChild() {}

    public static void main(String[] args) {
        var result = SurefireReports.surefireReports(Path.of(args[0])).collect(1);

        result.onSuccess(run -> System.out.println(run.testcasesByClass() + " " + run.failures()))
              .onFailure(cause -> System.out.println("FAILED: " + cause.message()));
        System.exit(result.isSuccess() ? 0 : 3);
    }
}
