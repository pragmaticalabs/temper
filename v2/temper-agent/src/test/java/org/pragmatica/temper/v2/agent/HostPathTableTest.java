package org.pragmatica.temper.v2.agent;

import org.pragmatica.temper.v2.agent.seam.HostPath;

import org.pragmatica.temper.v2.agent.seam.HostPathFlags;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
        assertThat(HostPath.LOADAVG.path()).isEqualTo("/proc/loadavg");
        assertThat(HostPath.ROOT_MEMORY_STAT.path()).isEqualTo("/sys/fs/cgroup/memory.stat");
    }

    @Test
    void aCgroupEntryTakesTheCgroupName() {
        assertThat(HostPath.CGROUP_MEMORY_MAX.in("temper.slice").unwrap()).isEqualTo("/sys/fs/cgroup/temper.slice/memory.max");
        assertThat(HostPath.CGROUP_MEMORY_CURRENT.in("a/b.service").unwrap()).isEqualTo("/sys/fs/cgroup/a/b.service/memory.current");
        assertThat(HostPath.CGROUP_MEMORY_STAT.in("user.slice").unwrap()).isEqualTo("/sys/fs/cgroup/user.slice/memory.stat");
    }

    @Test
    void theControlGroupTextOfSystemctlWithItsLeadingSlashNamesTheSameFileAsTheNameWithout() {
        var spelt = "/user.slice/user-1001.slice/user@1001.service/app.slice/temper-docker.service";

        assertThat(HostPath.CGROUP_MEMORY_MAX.in(spelt).unwrap()).isEqualTo(HostPath.CGROUP_MEMORY_MAX.in(spelt.substring(1)).unwrap())
                  .isEqualTo("/sys/fs/cgroup" + spelt + "/memory.max");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/../../etc", "../x", "x/../../../proc/meminfo", "", "/", ".", "..", "a/./b", "a//b", "a/", "//a", "a\u0000b"})
    void aNameThatIsNotAPathOfNamesIsUnreadableForEveryPerCgroupEntry(String name) {
        for (var entry : HostPath.values()) {
            if (HostPathFlags.perCgroup(entry)) {
                assertThat(FakeHost.isUnreadable(entry.in(name))).as(entry + " in " + name).isTrue();
            }
        }
    }

    @Test
    void onlyTheZfsEntriesAreZfsOnlyAndOnlyTheCgroupEntriesArePerCgroup() {
        assertThat(HostPath.values()).filteredOn(HostPathFlags::zfsOnly).containsExactly(HostPath.ARC_MAX, HostPath.ARCSTATS);
        assertThat(HostPath.values()).filteredOn(HostPathFlags::perCgroup)
                  .containsExactly(HostPath.CGROUP_MEMORY_CURRENT,
                                   HostPath.CGROUP_MEMORY_STAT,
                                   HostPath.CGROUP_MEMORY_PEAK,
                                   HostPath.CGROUP_MEMORY_MAX,
                                   HostPath.CGROUP_MEMORY_EVENTS,
                                   HostPath.CGROUP_MEMORY_EVENTS_LOCAL,
                                   HostPath.CGROUP_EVENTS,
                                   HostPath.CGROUP_OOM_GROUP,
                                   HostPath.CGROUP_DIR);
    }

    @Test
    void theWindowsPathsAreTheKernelsOwn() {
        assertThat(HostPath.VMSTAT.path()).isEqualTo("/proc/vmstat");
        assertThat(HostPath.CGROUP_MEMORY_EVENTS.in("temper.slice").unwrap()).isEqualTo("/sys/fs/cgroup/temper.slice/memory.events");
        assertThat(HostPath.CGROUP_MEMORY_EVENTS_LOCAL.in("temper.slice").unwrap()).isEqualTo("/sys/fs/cgroup/temper.slice/memory.events.local");
        assertThat(HostPath.cgroupRoot()).isEqualTo("/sys/fs/cgroup");
    }

    /// The entries the drift guard (WP6) reads, pinned as the kernel spells them.
    @Test
    void theDriftEntriesAreTheKernelsOwn() {
        assertThat(HostPath.PROC_SELF_STATUS.path()).isEqualTo("/proc/self/status");
        assertThat(HostPath.PROC_STATUS.of(4242)).isEqualTo("/proc/4242/status");
        assertThat(HostPath.PROC_CGROUP.of(4242)).isEqualTo("/proc/4242/cgroup");
        assertThat(HostPath.VM_MIN_FREE_KBYTES.path()).isEqualTo("/proc/sys/vm/min_free_kbytes");
        assertThat(HostPath.VM_WATERMARK_SCALE_FACTOR.path()).isEqualTo("/proc/sys/vm/watermark_scale_factor");
        assertThat(HostPath.CGROUP_EVENTS.in("temper.slice").unwrap()).isEqualTo("/sys/fs/cgroup/temper.slice/cgroup.events");
        assertThat(HostPath.CGROUP_OOM_GROUP.in("a/b.service").unwrap()).isEqualTo("/sys/fs/cgroup/a/b.service/memory.oom.group");
        assertThat(HostPath.CGROUP_ROOT.path()).isEqualTo("/sys/fs/cgroup");
        assertThat(HostPath.CGROUP_DIR.in("temper.slice").unwrap()).isEqualTo("/sys/fs/cgroup/temper.slice");
    }

    @Test
    void atqIsTheAbsolutePathOfTheOnlyProgram() {
        assertThat(HostPath.ATQ.path()).isEqualTo("/usr/bin/atq");
        assertThat(HostPath.values()).filteredOn(HostPathFlags::program).containsExactly(HostPath.ATQ);
    }

    @Test
    void onlyThePidEntriesArePerPidAndOnlyTheDirectoriesAreListed() {
        assertThat(HostPath.values()).filteredOn(HostPathFlags::perPid).containsExactly(HostPath.PROC_STATUS, HostPath.PROC_CGROUP);
        assertThat(HostPath.values()).filteredOn(HostPathFlags::listed).containsExactly(HostPath.CGROUP_ROOT, HostPath.CGROUP_DIR);
    }
}
