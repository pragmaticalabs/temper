package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.memory.Headroom;
import org.pragmatica.temper.v2.agent.memory.Overbook;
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

    /// O-1224 at 150 percent, all figures in bytes with 1 GiB = 1073741824. `available` empty: `MemAvailable` cannot be read.
    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "book at H,                          8589934592,  8589934592, 42949672960,          0, false, 4294967296",
        "book above H,                       8589934592, 10737418240, 42949672960,          0, false, 2147483648",
        "one byte under the percent,         8589934592, 12884901887, 42949672960,          0, false, 1",
        "book at the percent,                8589934592, 12884901888, 42949672960,          0, false, 0",
        "book above the percent,             8589934592, 13958643712, 42949672960,          0, false, 0",
        "one byte under the 6 GiB kept,      8589934592,  8589934592,  6442450943,          0, false, 0",
        "the 6 GiB kept,                     8589934592,  8589934592,  6442450944,          0, false, 0",
        "one byte above the 6 GiB kept,      8589934592,  8589934592,  6442450945,          0, false, 1",
        "memory one byte under the percent,  8589934592,  8589934592, 10737418239,          0, false, 4294967295",
        "memory one byte above the percent,  8589934592,  8589934592, 10737418241,          0, false, 4294967296",
        "accepted and not started counts,    8589934592,  8589934592, 11811160064, 4294967296, false, 1073741824",
        "never less than H - book,           8589934592,  4294967296,           0, 4294967296, false, 4294967296",
        "memory unreadable under H,          8589934592,  2147483648,            ,          0, false, 6442450944",
        "memory unreadable above H,          8589934592, 10737418240,            ,          0, false, 0",
        "H is 0,                                      0,           0, 42949672960,          0, false, 0",
        "H is 0 with a book,                          0,  2147483648, 42949672960,          0, false, 0",
        "loaded,                             8589934592,           0, 42949672960,          0, true,  0"})
    void freeOnAnOverbookedHost(String name, long h, long book, Long available, long unstarted, boolean loaded, long free) {
        var overbook = Overbook.overbook(150, Option.option(available), unstarted, loaded, false, false);

        assertThat(Headroom.free(h, book, Option.some(overbook))).isEqualTo(free);
    }

    @ParameterizedTest(name = "book {0}")
    @CsvSource({"4294967296, 4294967296", "8589934591, 1", "8589934592, 0", "10737418240, 0"})
    void aPacedHostHasFreeWhatHLeaves_andNothingAboveIt(long book, long free) {
        var overbook = Overbook.overbook(150, Option.some(42949672960L), 0, false, false, true);

        assertThat(Headroom.free(8589934592L, book, Option.some(overbook))).isEqualTo(free);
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
