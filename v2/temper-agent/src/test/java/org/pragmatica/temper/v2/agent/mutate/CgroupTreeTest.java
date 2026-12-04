package org.pragmatica.temper.v2.agent.mutate;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// MU1 (D1272-1280): the driver's and each mutant's sub-cgroup. A mutant is ended by `cgroup.kill` at ITS cgroup, never the
/// unit's; its limit is `b - D`; its processes sit at -700 under the driver's -800 (N8).
class CgroupTreeTest {
    private static final long GIB = 1L << 30;

    private final RecordingCgroupFs fs = new RecordingCgroupFs();
    private final CgroupTree tree = CgroupTree.cgroupTree(fs, 8 * GIB, GIB / 2).unwrap();

    @Test
    void killWritesTheMutantsOwnCgroupAndNeverTheUnitRoot() {
        tree.kill("m2").unwrap();

        assertThat(fs.log).containsExactly("write m-m2/cgroup.kill=1");
        assertThat(fs.log).noneMatch(entry -> entry.startsWith("write cgroup.kill"));
    }

    @Test
    void aMutantsMemoryMaxIsTheBudgetMinusTheDriversNeed() {
        tree.open("m1").unwrap();

        assertThat(fs.log).containsExactly("create m-m1", "write m-m1/memory.max=" + (8 * GIB - GIB / 2));
    }

    @Test
    void aMutantsProcessGoesIntoItsCgroupAtMinusSevenHundred() {
        tree.admit("m1", 4242).unwrap();

        assertThat(fs.log).containsExactly("write m-m1/cgroup.procs=4242", "proc 4242/oom_score_adj=-700");
    }

    @Test
    void theDriverLeavesTheUnitRootBeforeTheControllersAreHandedToTheChildren() {
        tree.joinDriver(77).unwrap();

        assertThat(fs.log).containsExactly("create driver",
                                           "write driver/cgroup.procs=77",
                                           "write cgroup.subtree_control=+memory +cpu");
    }

    @Test
    void aDriverNeedNotBelowTheBudgetLeavesNoRoomForAMutantAndIsRefused() {
        assertThat(CgroupTree.cgroupTree(fs, GIB, GIB).isFailure()).isTrue();
        assertThat(CgroupTree.cgroupTree(fs, GIB, 2 * GIB).isFailure()).isTrue();
        assertThat(CgroupTree.cgroupTree(fs, GIB, -1).isFailure()).isTrue();
    }

    @Test
    void aMutantIdThatWouldLeaveItsDirectoryIsRefusedBeforeAnyWrite() {
        for (var bad : new String[]{"..", ".", "a/b", "", "../x", "a b"}) {
            assertThat(tree.open(bad).isFailure()).as(bad).isTrue();
            assertThat(tree.kill(bad).isFailure()).as(bad).isTrue();
            assertThat(tree.admit(bad, 1).isFailure()).as(bad).isTrue();
        }
        assertThat(fs.log).isEmpty();
    }

    @Test
    void cpuUsageIsReadFromTheMutantsCpuStat() {
        fs.file("m-m1", "cpu.stat", "usage_usec 1234567\nuser_usec 1000000\nsystem_usec 234567\n");

        assertThat(tree.cpuUsec("m1").unwrap()).isEqualTo(1_234_567L);
    }

    @Test
    void anOomIsTheOomCounterOfMemoryEventsLocalOfTheMutantsCgroup() {
        fs.file("m-m1", "memory.events.local", "low 0\nhigh 0\nmax 12\noom 1\noom_kill 1\n");
        fs.file("m-m2", "memory.events.local", "low 0\nhigh 0\nmax 0\noom 0\noom_kill 0\n");
        fs.file("", "memory.events.local", "oom 5\n");

        assertThat(tree.oomed("m1").unwrap()).isTrue();
        assertThat(tree.oomed("m2").unwrap()).isFalse();
    }

    @Test
    void theOomCounterDecidesNotTheOomKillCounter() {
        fs.file("m-m1", "memory.events.local", "max 3\noom 2\noom_kill 0\n");
        fs.file("m-m2", "memory.events.local", "max 3\noom 0\noom_kill 4\n");

        assertThat(tree.oomed("m1").unwrap()).isTrue();
        assertThat(tree.oomed("m2").unwrap()).isFalse();
    }

    @Test
    void aMissingOrMalformedCounterIsAFailureNeverAZero() {
        fs.file("m-m1", "cpu.stat", "usage_usec abc\n");
        fs.file("m-m2", "cpu.stat", "user_usec 5\n");

        assertThat(tree.cpuUsec("m1").isFailure()).isTrue();
        assertThat(tree.cpuUsec("m2").isFailure()).isTrue();
        assertThat(tree.cpuUsec("m3").isFailure()).isTrue();
        assertThat(tree.oomed("m3").isFailure()).isTrue();
    }
}
