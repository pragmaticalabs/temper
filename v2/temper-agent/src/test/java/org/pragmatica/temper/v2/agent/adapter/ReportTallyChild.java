package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.report.LaunchMarker;

/// The two report readers of the seal (`ReportCounter.tally`, `ReportedClasses.read`) run in a JVM of their own, under the heap the test gives it (`-Xmx`): `<root>` is a tree of reports.
/// Prints `counts=<counts> classes=<classes>` and exits 0 when both read the tree; prints `FAILED: <type> <message>` and exits 3 when a read failed with a cause. An `OutOfMemoryError` is the JVM's own exit.
public final class ReportTallyChild {
    private ReportTallyChild() {}

    public static void main(String[] args) {
        var root = Path.of(args[0]);
        var marker = LaunchMarker.launchMarker(1).unwrap();
        var result = Result.all(ReportCounter.tally(root, marker), ReportedClasses.read(root, marker))
                           .map((tally, classes) -> "counts=" + tally.counts() + " classes=" + classes);

        result.onSuccess(System.out::println)
              .onFailure(cause -> System.out.println("FAILED: " + cause.getClass().getSimpleName() + " " + cause.message()));
        System.exit(result.isSuccess() ? 0 : 3);
    }
}
