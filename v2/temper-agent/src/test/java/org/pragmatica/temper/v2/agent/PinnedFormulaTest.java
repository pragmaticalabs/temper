package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.memory.MemoryStat;
import org.pragmatica.temper.v2.agent.memory.Pinned;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// IA'' (D567): pinned(cg) = memory.current - (active_file + inactive_file - file_dirty - file_writeback) - slab_reclaimable.
/// S2.md 137: a fake memory.stat with mlocked file pages and with dirty pages, both count as pinned. Plan mutations 13
/// (drop file_dirty/file_writeback) and 14 (current - (file - shmem) - slab_reclaimable) must go red here.
class PinnedFormulaTest {
    private static long pinnedOf(long current, Map<String, Long> stat) {
        var read = MemoryStat.memoryStat(HostPath.CGROUP_MEMORY_STAT, FakeHost.statText(stat)).flatMap(parsed -> Pinned.pinned(current, parsed));
        return read.unwrap();
    }

    @Test
    void cleanCacheIsSubtracted() {
        assertThat(pinnedOf(1000, FakeHost.stat(300, 200, 0, 0, 0))).isEqualTo(500);
    }

    @Test
    void dirtyAndWritebackPagesStayPinned() {
        // 500 file pages of which 50 are dirty and 30 under writeback: only 420 can be dropped.
        assertThat(pinnedOf(1000, FakeHost.stat(300, 200, 50, 30, 0))).isEqualTo(580);
    }

    @Test
    void dirtyAloneAndWritebackAloneEachCount() {
        assertThat(pinnedOf(1000, FakeHost.stat(300, 200, 50, 0, 0))).isEqualTo(550);
        assertThat(pinnedOf(1000, FakeHost.stat(300, 200, 0, 30, 0))).isEqualTo(530);
    }

    @Test
    void mlockedFilePagesStayPinned() {
        // `file` counts mlocked file pages (200) and shmem (100); active_file + inactive_file do not: the file LRUs hold 500.
        var stat = new TreeMap<>(FakeHost.stat(300, 200, 0, 0, 0));
        stat.put("file", 800L);
        stat.put("shmem", 100L);
        stat.put("unevictable", 200L);

        assertThat(pinnedOf(1000, stat)).isEqualTo(500);
    }

    @Test
    void reclaimableSlabIsSubtracted() {
        assertThat(pinnedOf(1000, FakeHost.stat(300, 200, 0, 0, 40))).isEqualTo(460);
    }

    @Test
    void everyTermTogether() {
        assertThat(pinnedOf(10_000, FakeHost.stat(3000, 2000, 500, 300, 400))).isEqualTo(10_000 - (5000 - 800) - 400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"active_file", "inactive_file", "file_dirty", "file_writeback", "slab_reclaimable"})
    void aMissingFieldIsRefusedNotReadAsZero(String missing) {
        var stat = new TreeMap<>(FakeHost.stat(300, 200, 50, 30, 40));
        stat.remove(missing);

        assertThat(MemoryStat.memoryStat(HostPath.CGROUP_MEMORY_STAT, FakeHost.statText(stat)).flatMap(parsed -> Pinned.pinned(1000, parsed)).isFailure()).isTrue();
    }

    @Test
    void aNonNumericValueIsRefused() {
        assertThat(MemoryStat.memoryStat(HostPath.CGROUP_MEMORY_STAT, "anon 12\nactive_file lots\n").isFailure()).isTrue();
    }

    @Test
    void aLineWithoutValueIsRefused() {
        assertThat(MemoryStat.memoryStat(HostPath.CGROUP_MEMORY_STAT, "anon\n").isFailure()).isTrue();
    }

    @Test
    void readsMemoryCurrentAndMemoryStatOfTheNamedCgroup(@TempDir Path root) {
        var host = FakeHost.under(root).cgroup("temper.slice", 1000, FakeHost.stat(300, 200, 50, 30, 40));

        assertThat(Cgroups.cgroups(host.files()).pinned("temper.slice").unwrap()).isEqualTo(1000 - (500 - 80) - 40);
    }

    @Test
    void anUnknownCgroupIsRefused(@TempDir Path root) {
        assertThat(Cgroups.cgroups(FakeHost.under(root).files()).pinned("nope.slice").isFailure()).isTrue();
    }
}
