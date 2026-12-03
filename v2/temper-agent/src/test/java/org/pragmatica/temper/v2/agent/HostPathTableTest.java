package org.pragmatica.temper.v2.agent;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// The table's values, pinned once: OpenZFS exposes the ARC statistics at `/proc/spl/kstat/zfs/arcstats` (checked on
/// bigboy, C-S2-HOSTREAD H1); `/sys/module/zfs/kstat/arcstats` does not exist. A wrong value here turns the host test
/// `PathTableHostIT` red on a ZFS host.
class HostPathTableTest {
    @Test
    void arcstatsIsUnderProcSplKstat() {
        assertThat(HostPath.ARCSTATS.path()).isEqualTo("/proc/spl/kstat/zfs/arcstats");
    }

    @Test
    void theArcParameterIsTheModuleParameter() {
        assertThat(HostPath.ARC_MAX.path()).isEqualTo("/sys/module/zfs/parameters/zfs_arc_max");
    }

    @Test
    void theFixedPathsAreTheKernelsOwn() {
        assertThat(HostPath.MEMINFO.path()).isEqualTo("/proc/meminfo");
        assertThat(HostPath.ROOT_MEMORY_STAT.path()).isEqualTo("/sys/fs/cgroup/memory.stat");
    }

    @Test
    void aCgroupEntryTakesTheCgroupName() {
        assertThat(HostPath.CGROUP_MEMORY_MAX.in("temper.slice")).isEqualTo("/sys/fs/cgroup/temper.slice/memory.max");
        assertThat(HostPath.CGROUP_MEMORY_CURRENT.in("a/b.service")).isEqualTo("/sys/fs/cgroup/a/b.service/memory.current");
        assertThat(HostPath.CGROUP_MEMORY_STAT.in("user.slice")).isEqualTo("/sys/fs/cgroup/user.slice/memory.stat");
    }

    @Test
    void onlyTheZfsEntriesAreZfsOnlyAndOnlyTheCgroupEntriesArePerCgroup() {
        assertThat(HostPath.values()).filteredOn(HostPath::zfsOnly).containsExactly(HostPath.ARC_MAX, HostPath.ARCSTATS);
        assertThat(HostPath.values()).filteredOn(HostPath::perCgroup)
                                     .containsExactly(HostPath.CGROUP_MEMORY_CURRENT,
                                                      HostPath.CGROUP_MEMORY_STAT,
                                                      HostPath.CGROUP_MEMORY_MAX);
    }
}
