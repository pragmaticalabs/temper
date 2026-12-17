package org.pragmatica.temper.v2.agent.manifest;

import java.nio.file.Path;

import static org.pragmatica.temper.v2.agent.adapter.ManifestCollector.manifestCollector;

/// The manifest read run flat out in a JVM of its own, under the flags the test gives it: `<workspace> <out> <seconds>` reads the workspace's expected set again and again until the
/// deadline, so the heap churns the way a manifest-heavy ticket makes it churn. Prints `reads=<n>` and exits 0; a read that fails exits 3.
public final class ManifestLoadChild {
    private ManifestLoadChild() {}

    public static void main(String[] args) {
        var workspace = Path.of(args[0]);
        var collector = manifestCollector(Path.of(args[1]));
        var deadline = System.nanoTime() + Long.parseLong(args[2]) * 1_000_000_000L;
        var reads = 0;

        while (System.nanoTime() < deadline) {
            if (collector.expected(workspace, CollectorFixture.SPEC).isFailure()) {
                System.exit(3);
            }
            reads++;
        }
        System.out.println("reads=" + reads);
    }
}
