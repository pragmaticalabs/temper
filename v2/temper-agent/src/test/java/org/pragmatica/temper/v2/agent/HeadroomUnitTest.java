package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.memory.Headroom;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// AD1 (D710-712) and D762: pinned_residue = pinned(temper.slice) - pinned(temper-agent.service) - sum pinned(job cgroups);
/// H = Q - A - pinned_residue; free = H - book. Q is the memory.max of temper.slice (D567-569).
class HeadroomUnitTest {
    private static final String QUEUE = "temper.slice";
    private static final String AGENT = "temper.slice/temper-agent.service";
    private static final String JOB = "temper.slice/temper-job-7.service";
    private static final String ISO = "temper.slice/temper-iso-9.slice";

    private static FakeHost host(Path root) {
        return FakeHost.under(root)
                       .cgroup(QUEUE, 10_000, FakeHost.stat(2000, 1000, 100, 0, 200))
                       .cgroup(AGENT, 1500, FakeHost.stat(0, 0, 0, 0, 0))
                       .cgroup(JOB, 3000, FakeHost.stat(500, 500, 0, 0, 0))
                       .cgroup(ISO, 2000, FakeHost.stat(0, 400, 0, 0, 100));
    }

    @Test
    void residueIsQueueMinusAgentMinusEveryJobCgroup(@TempDir Path root) {
        // pinned: queue 10000 - (3000 - 100) - 200 = 6900; agent 1500; job 2000; iso 2000 - 400 - 100 = 1500
        var residue = Cgroups.cgroups(host(root).files()).residue(QUEUE, AGENT, List.of(JOB, ISO)).unwrap();

        assertThat(residue).isEqualTo(6900 - 1500 - 2000 - 1500);
    }

    @Test
    void anIsolatedSliceLeftOutOfTheListStaysInTheResidue(@TempDir Path root) {
        var residue = Cgroups.cgroups(host(root).files()).residue(QUEUE, AGENT, List.of(JOB)).unwrap();

        assertThat(residue).isEqualTo(6900 - 1500 - 2000);
    }

    @Test
    void aJobCgroupThatIsNotThereSubtractsNothing(@TempDir Path root) {
        var residue = Cgroups.cgroups(host(root).files()).residue(QUEUE, AGENT, List.of(JOB, "temper.slice/gone.service")).unwrap();

        assertThat(residue).isEqualTo(6900 - 1500 - 2000);
    }

    @Test
    void aJobCgroupThatCannotBeReadRefusesTheResidue(@TempDir Path root) {
        var host = host(root).unreadable(HostPath.CGROUP_MEMORY_CURRENT.in("temper.slice/stuck.service").unwrap());

        assertThat(Cgroups.cgroups(host.files()).residue(QUEUE, AGENT, List.of(JOB, "temper.slice/stuck.service")).isFailure()).isTrue();
    }

    @Test
    void residueNeverReadsBelowZero() {
        // marked guess: a skew between reads must not raise H above H_nominal = Q - A
        assertThat(Headroom.residue(1000, 600, List.of(300L, 300L))).isZero();
    }

    @Test
    void residueFromThePureArithmetic() {
        assertThat(Headroom.residue(1000, 100, List.of(200L, 300L))).isEqualTo(400);
    }

    @Test
    void hIsQMinusAMinusResidue() {
        assertThat(Headroom.h(8000, 1500, 400)).isEqualTo(6100);
    }

    @Test
    void hMayBeNegativeAndIsNotClamped() {
        assertThat(Headroom.h(1000, 1500, 400)).isEqualTo(-900);
    }

    @Test
    void freeIsHMinusBook() {
        assertThat(Headroom.free(6100, 2500, Option.none())).isEqualTo(3600);
    }

    @Test
    void qIsTheMemoryMaxOfTheQueueSlice(@TempDir Path root) {
        var host = FakeHost.under(root).file(HostPath.CGROUP_MEMORY_MAX.in(Cgroups.QUEUE).unwrap(), "13958643712\n");

        assertThat(Cgroups.cgroups(host.files()).memoryMax(QUEUE).unwrap()).isEqualTo(13_958_643_712L);
    }

    @Test
    void anUnlimitedMemoryMaxIsRefusedBecauseThereIsNoQ(@TempDir Path root) {
        var host = FakeHost.under(root).file(HostPath.CGROUP_MEMORY_MAX.in(Cgroups.QUEUE).unwrap(), "max\n");

        assertThat(Cgroups.cgroups(host.files()).memoryMax(QUEUE).isFailure()).isTrue();
    }

    @Test
    void partitionsAreThePinnedBytesOfTheThreeSlices(@TempDir Path root) {
        var host = FakeHost.under(root)
                           .cgroup("temper.slice", 10_000, FakeHost.stat(1000, 0, 0, 0, 0))
                           .cgroup("user.slice", 5000, FakeHost.stat(0, 500, 0, 0, 0))
                           .cgroup("system.slice", 2000, FakeHost.stat(100, 100, 0, 0, 0));
        var partitions = Cgroups.cgroups(host.files()).partitions().unwrap();

        assertThat(partitions.queue()).isEqualTo(9000);
        assertThat(partitions.login()).isEqualTo(4500);
        assertThat(partitions.standing()).isEqualTo(1800);
    }
}
