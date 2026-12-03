package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// A cgroup memory figure is never negative: a negative `memory.current` made `pinned(queue)` smaller than the agent and jobs
/// beside it, so the residue clamped to 0 and `H = Q - A` admitted more (S2 fix list, item 1). It is refused as `Unreadable` (`HostGrammarTest` pins the type at the parse), never a figure.
class KernelNegativeFigureTest {
    private static final String QUEUE = Cgroups.QUEUE;

    private static FakeHost queue(Path root, String current) {
        return FakeHost.under(root)
                       .file(HostPath.CGROUP_MEMORY_CURRENT.in(QUEUE).unwrap(), current)
                       .file(HostPath.CGROUP_MEMORY_STAT.in(QUEUE).unwrap(), FakeHost.statText(FakeHost.stat(0, 0, 0, 0, 0)));
    }

    /// Refused for being negative (`Result.all` may wrap the `Unreadable` of one figure, so the message is what is read).
    private static boolean isRefusedAsNegative(Result<Long> read) {
        return read.fold(cause -> cause.message().contains("is negative"), _ -> false);
    }

    @Test
    void aNegativeMemoryCurrentOfTheQueueSliceIsUnreadable(@TempDir Path root) {
        var read = Cgroups.cgroups(queue(root, "-5\n").files()).pinned(QUEUE);

        assertThat(isRefusedAsNegative(read)).isTrue();
    }

    @Test
    void aNegativeMemoryMaxIsUnreadable(@TempDir Path root) {
        var host = FakeHost.under(root).file(HostPath.CGROUP_MEMORY_MAX.in(QUEUE).unwrap(), "-5\n");

        assertThat(isRefusedAsNegative(Cgroups.cgroups(host.files()).memoryMax(QUEUE))).isTrue();
    }

    @Test
    void aNonNegativeMemoryCurrentIsStillRead(@TempDir Path root) {
        assertThat(Cgroups.cgroups(queue(root, "0\n").files()).pinned(QUEUE).unwrap()).isZero();
    }
}
