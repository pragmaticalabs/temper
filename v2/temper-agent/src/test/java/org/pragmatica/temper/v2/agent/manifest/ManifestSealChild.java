package org.pragmatica.temper.v2.agent.manifest;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.pragmatica.lang.Result;

import static org.pragmatica.temper.v2.agent.adapter.ManifestCollector.manifestCollector;

/// `<workspace> <out> <reads>`: the manifest read of a seal, `reads` of them at the same time, every answer held until all are there. Prints `reads=<n> live-MiB=<heap after a full
/// collection, the answers still held>` and exits 0; a read that fails exits 4.
public final class ManifestSealChild {
    private ManifestSealChild() {}

    public static void main(String[] args) throws Exception {
        var workspace = Path.of(args[0]);
        var collector = manifestCollector(Path.of(args[1]));
        var count = Integer.parseInt(args[2]);
        Callable<Result<?>> read = () -> collector.expected(workspace, CollectorFixture.SPEC);
        var held = new ArrayList<Result<?>>();

        try (var pool = Executors.newFixedThreadPool(count)) {
            for (var answer : pool.invokeAll(Collections.nCopies(count, read))) {
                held.add(answer.get());
            }
        }
        if (held.stream().anyMatch(Result::isFailure)) {
            System.exit(4);
        }
        System.gc();
        System.out.println("reads=" + held.size() + " live-MiB=" + ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed() / (1L << 20));
    }
}
