package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.HostError;

import static org.assertj.core.api.Assertions.assertThat;

/// MU1 (D1272-1280): the driver's and each mutant's sub-cgroup. A mutant is ended by `cgroup.kill` at ITS cgroup, never the
/// unit's; its limit is `b - D`; its processes sit at -700 under the driver's -800 (N8).
class CgroupTreeTest {
    private static final long GIB = 1L << 30;

    private final RecordingCgroupFs fs = new RecordingCgroupFs().process(77, "", -800);
    private final CgroupTree tree = CgroupTree.cgroupTree(fs, 8 * GIB, GIB / 2).unwrap();

    /// The production order: the driver leaves the unit root first, then a mutant's cgroup is opened; the log starts empty.
    private void joined() {
        tree.joinDriver(77).unwrap();
        fs.log.clear();
    }

    private void opened(String mid) {
        joined();
        tree.open(mid).unwrap();
        fs.log.clear();
    }

    private static Cause causeOf(Result<?> result) {
        return result.fold(cause -> cause, _ -> Causes.cause("succeeded"));
    }

    @Test
    void killWritesTheMutantsOwnCgroupAndNeverTheUnitRoot() {
        opened("m2");
        tree.kill("m2").unwrap();

        assertThat(fs.log).containsExactly("write m-m2/cgroup.kill=1");
        assertThat(fs.log).noneMatch(entry -> entry.startsWith("write cgroup.kill"));
    }

    @Test
    void aMutantsMemoryMaxIsTheBudgetMinusTheDriversNeed() {
        joined();
        tree.open("m1").unwrap();

        assertThat(fs.log).containsExactly("create m-m1", "write m-m1/memory.max=" + (8 * GIB - GIB / 2));
    }

    @Test
    void aMutantsProcessGoesIntoItsCgroupAtMinusSevenHundred() {
        opened("m1");
        fs.process(4242, "driver", -800);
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
        joined();
        for (var bad : new String[]{"..", ".", "a/b", "", "../x", "a b"}) {
            assertThat(tree.open(bad).isFailure()).as(bad).isTrue();
            assertThat(tree.kill(bad).isFailure()).as(bad).isTrue();
            assertThat(tree.admit(bad, 1).isFailure()).as(bad).isTrue();
        }
        assertThat(fs.log).isEmpty();
    }

    @Test
    void cpuUsageIsReadFromTheMutantsCpuStat() {
        opened("m1");
        fs.file("m-m1", "cpu.stat", "usage_usec 1234567\nuser_usec 1000000\nsystem_usec 234567\n");

        assertThat(tree.cpuUsec("m1").unwrap()).isEqualTo(1_234_567L);
    }

    @Test
    void anOomIsTheOomCounterOfMemoryEventsLocalOfTheMutantsCgroup() {
        opened("m1");
        tree.open("m2").unwrap();
        fs.file("m-m1", "memory.events.local", "low 0\nhigh 0\nmax 12\noom 1\noom_kill 1\n");
        fs.file("m-m2", "memory.events.local", "low 0\nhigh 0\nmax 0\noom 0\noom_kill 0\n");
        fs.file("", "memory.events.local", "oom 5\n");

        assertThat(tree.oomed("m1").unwrap()).isTrue();
        assertThat(tree.oomed("m2").unwrap()).isFalse();
    }

    /// #577: a process of the mutant killed by a limit above its own cgroup (the unit's, the host's) counts `oom_kill` here with `oom` 0: that
    /// mutant lost a process to memory, so it is neither a killed mutant nor a survivor.
    @Test
    void eitherOomCounterDecides() {
        opened("m1");
        tree.open("m2").unwrap();
        tree.open("m3").unwrap();
        fs.file("m-m1", "memory.events.local", "max 3\noom 2\noom_kill 0\n");
        fs.file("m-m2", "memory.events.local", "max 3\noom 0\noom_kill 4\n");
        fs.file("m-m3", "memory.events.local", "max 3\noom 0\noom_kill 0\n");

        assertThat(tree.oomed("m1").unwrap()).isTrue();
        assertThat(tree.oomed("m2").unwrap()).isTrue();
        assertThat(tree.oomed("m3").unwrap()).isFalse();
    }

    @Test
    void aMissingOrMalformedCounterIsAFailureNeverAZero() {
        opened("m1");
        tree.open("m2").unwrap();
        fs.file("m-m1", "cpu.stat", "usage_usec abc\n");
        fs.file("m-m2", "cpu.stat", "user_usec 5\n");

        assertThat(tree.cpuUsec("m1").isFailure()).isTrue();
        assertThat(tree.cpuUsec("m2").isFailure()).isTrue();
        assertThat(tree.cpuUsec("m3").isFailure()).isTrue();
        assertThat(tree.oomed("m3").isFailure()).isTrue();
    }

    @Test
    void aCounterFileThatIsNotThereIsAbsentAndOneThatCannotBeReadIsUnreadableNeverADefault() {
        opened("m1");
        fs.file("m-m1", "cpu.stat", "usage_usec 5\n").unreadable("m-m1", "cpu.stat");
        fs.file("m-m1", "memory.events.local", "oom 0\n").unreadable("m-m1", "memory.events.local");

        assertThat(causeOf(tree.cpuUsec("m1"))).isInstanceOf(HostError.Unreadable.class);
        assertThat(causeOf(tree.oomed("m1"))).isInstanceOf(HostError.Unreadable.class);
        assertThat(causeOf(tree.cpuUsec("m2"))).isInstanceOf(HostError.Absent.class);
        assertThat(causeOf(tree.oomed("m2"))).isInstanceOf(HostError.Absent.class);
    }

    @Test
    void aDriverChildLeftInTheUnitRootMakesTheHandoverRefuseLoudly() {
        fs.fork(77);

        assertThat(tree.joinDriver(77).isFailure()).isTrue();
    }

    @Test
    void gateArgvHoldsTheBuildOnAReadBeforeItExecs() {
        assertThat(Gate.argv(List.of("mvn", "-B", "test")))
                .containsExactly("sh", "-c", "read -r _ && exec \"$@\"", "sh", "mvn", "-B", "test");
    }

    @Test
    void aTestChildThatForksAtOnceIsBornInTheMutantsCgroup() {
        opened("m1");
        var launcher = new ModelLauncher(fs, 77);

        tree.start("m1", List.of("mvn", "test"), launcher).unwrap();

        assertThat(launcher.forked).isNotEmpty();
        assertThat(launcher.forked).allSatisfy(pid -> assertThat(fs.cgroupOf(pid)).isEqualTo("m-m1"));
        assertThat(fs.cgroupOf(fs.fork(launcher.forked.getFirst()))).isEqualTo("m-m1");
    }

    @Test
    void theMoveAndTheOomScoreComeBeforeTheRelease() {
        opened("m1");
        var launcher = new ModelLauncher(fs, 77);

        var held = tree.start("m1", List.of("mvn", "test"), launcher).unwrap();

        assertThat(fs.log).containsExactly("write m-m1/cgroup.procs=" + held.pid(),
                                           "proc " + held.pid() + "/oom_score_adj=-700",
                                           "release " + held.pid());
    }

    @Test
    void aBuildStartedWithoutTheGateForksBeforeAnyMoveSoTheModelCatchesTheEscape() {
        opened("m1");
        var launcher = new ModelLauncher(fs, 77);

        var held = launcher.launch(List.of("mvn", "test")).unwrap();
        tree.admit("m1", held.pid()).unwrap();

        assertThat(launcher.forked).isNotEmpty();
        assertThat(launcher.forked).allSatisfy(pid -> assertThat(fs.cgroupOf(pid)).isEqualTo("driver"));
    }

    @Test
    void aLauncherThatExitsBeforeTheMoveIsRefusedAbortedAndNeverReleased() {
        opened("m1");
        var launcher = new ModelLauncher(fs, 77).dyingBeforeTheMove();

        var started = tree.start("m1", List.of("mvn", "test"), launcher);

        assertThat(started.isFailure()).isTrue();
        assertThat(launcher.aborted).isTrue();
        assertThat(launcher.released).isFalse();
        assertThat(launcher.forked).isEmpty();
        assertThat(fs.log).noneMatch(entry -> entry.startsWith("proc "));
    }

    @Test
    void aReleaseThatFailsAbortsTheLauncherToo() {
        opened("m1");
        var launcher = new ModelLauncher(fs, 77).failingRelease();

        assertThat(tree.start("m1", List.of("mvn", "test"), launcher).isFailure()).isTrue();
        assertThat(launcher.aborted).isTrue();
        assertThat(launcher.forked).isEmpty();
    }

    @Test
    void anAbortThatFailsLeavesTheCauseOfTheMoveNotTheCauseOfTheAbort() {
        opened("m1");
        var launcher = new ModelLauncher(fs, 77).dyingBeforeTheMove().failingAbort();

        var cause = causeOf(tree.start("m1", List.of("mvn", "test"), launcher));

        assertThat(cause.message()).doesNotContain("abort refused");
        assertThat(launcher.released).isFalse();
    }

    @Test
    void aMutantIdThatIsNotAPlainNameLaunchesNothing() {
        joined();
        var launcher = new ModelLauncher(fs, 77);

        assertThat(tree.start("../x", List.of("mvn", "test"), launcher).isFailure()).isTrue();
        assertThat(launcher.launched).isZero();
    }
}
