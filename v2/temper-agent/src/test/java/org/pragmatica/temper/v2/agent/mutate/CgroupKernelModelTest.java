package org.pragmatica.temper.v2.agent.mutate;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.HostError;

import static org.assertj.core.api.Assertions.assertThat;

/// The recording fake refuses what the kernel refuses (F4), so a test that drives the tree out of production order or into a
/// kernel rule fails here the way it would on the host. Rules the fake cannot model are listed in the lane facts file as H6 items.
class CgroupKernelModelTest {
    private final RecordingCgroupFs fs = new RecordingCgroupFs().process(1, "", -800);

    private static Cause causeOf(Result<?> result) {
        return result.fold(cause -> cause, _ -> Causes.cause("succeeded"));
    }

    @Test
    void controllersCannotBeEnabledInACgroupThatHoldsAProcess() {
        assertThat(fs.write("", "cgroup.subtree_control", "+memory +cpu").isFailure()).isTrue();

        fs.create("driver").unwrap();
        fs.write("driver", "cgroup.procs", "1").unwrap();

        assertThat(fs.write("", "cgroup.subtree_control", "+memory +cpu").isSuccess()).isTrue();
    }

    @Test
    void aProcessCannotJoinACgroupThatEnablesControllers() {
        fs.create("driver").unwrap();
        fs.write("driver", "cgroup.procs", "1").unwrap();
        fs.write("", "cgroup.subtree_control", "+memory +cpu").unwrap();
        fs.process(5, "driver", -800);

        assertThat(fs.write("", "cgroup.procs", "5").isFailure()).isTrue();
        assertThat(fs.cgroupOf(5)).isEqualTo("driver");
    }

    @Test
    void aControllerTheUnitWasNotDelegatedCannotBeEnabled() {
        fs.create("driver").unwrap();
        fs.write("driver", "cgroup.procs", "1").unwrap();

        assertThat(fs.write("", "cgroup.subtree_control", "+io").isFailure()).isTrue();
    }

    @Test
    void aMemoryLimitNeedsTheMemoryControllerEnabledByTheParent() {
        fs.create("m-a").unwrap();

        assertThat(fs.write("m-a", "memory.max", "1024").isFailure()).isTrue();

        fs.create("driver").unwrap();
        fs.write("driver", "cgroup.procs", "1").unwrap();
        fs.write("", "cgroup.subtree_control", "+memory +cpu").unwrap();
        fs.create("m-b").unwrap();

        assertThat(fs.write("m-b", "memory.max", "1024").isSuccess()).isTrue();
    }

    @Test
    void memoryEventsExistOnlyWhereTheMemoryControllerIsEnabled() {
        fs.create("m-a").unwrap();
        fs.file("m-a", "memory.events.local", "oom 0\n");

        assertThat(fs.find("m-a", "memory.events.local").unwrap().isEmpty()).isTrue();
    }

    @Test
    void aSecondCreateOfTheSameCgroupIsRefused() {
        fs.create("m-a").unwrap();

        assertThat(fs.create("m-a").isFailure()).isTrue();
    }

    @Test
    void aWriteToACgroupThatWasNeverCreatedIsRefused() {
        assertThat(fs.write("m-nope", "cgroup.kill", "1").isFailure()).isTrue();
        assertThat(fs.write("m-nope", "cgroup.procs", "1").isFailure()).isTrue();
    }

    @Test
    void aPidThatIsGoneCannotBeMovedAndHasNoProcFile() {
        fs.create("m-a").unwrap();
        fs.process(9, "", -800);
        fs.exit(9);

        assertThat(fs.write("m-a", "cgroup.procs", "9").isFailure()).isTrue();
        assertThat(fs.writeProc(9, "oom_score_adj", "-700").isFailure()).isTrue();
    }

    @Test
    void aMovedProcessTakesNoneOfItsAlreadyForkedChildren() {
        fs.create("m-a").unwrap();
        fs.process(7, "", -800);
        var child = fs.fork(7);

        fs.write("m-a", "cgroup.procs", "7").unwrap();

        assertThat(fs.cgroupOf(7)).isEqualTo("m-a");
        assertThat(fs.cgroupOf(child)).isEmpty();
        assertThat(fs.cgroupOf(fs.fork(7))).isEqualTo("m-a");
    }

    @Test
    void cgroupKillTakesOneAndEndsEveryMember() {
        fs.create("m-a").unwrap();
        fs.process(7, "m-a", -700);
        var child = fs.fork(7);

        assertThat(fs.write("m-a", "cgroup.kill", "0").isFailure()).isTrue();
        assertThat(fs.alive(7)).isTrue();

        fs.write("m-a", "cgroup.kill", "1").unwrap();

        assertThat(fs.alive(7)).isFalse();
        assertThat(fs.alive(child)).isFalse();
    }

    @Test
    void aProcessMayRaiseItsOomScoreAdjButNeverLowerIt() {
        fs.process(7, "", -700);

        assertThat(fs.writeProc(7, "oom_score_adj", "-800").isFailure()).isTrue();
        assertThat(fs.writeProc(7, "oom_score_adj", "-600").isSuccess()).isTrue();
    }

    @Test
    void aFileThatIsThereButCannotBeReadIsUnreadableNeverAbsent() {
        fs.create("m-a").unwrap();
        fs.file("m-a", "cpu.stat", "usage_usec 1\n").unreadable("m-a", "cpu.stat");

        assertThat(causeOf(fs.find("m-a", "cpu.stat"))).isInstanceOf(HostError.Unreadable.class);
        assertThat(fs.find("m-a", "cgroup.events").unwrap().isEmpty()).isTrue();
    }
}
