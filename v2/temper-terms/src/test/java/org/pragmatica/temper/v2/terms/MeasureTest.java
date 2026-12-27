package org.pragmatica.temper.v2.terms;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// `measure <host>`: one formula turns what a machine reports into its terms file, so a new kind of builder needs no file of its own. The fixture is a
/// 32 GB cloud server without ZFS; its expected numbers are the ones the earlier builders of that size booked by hand.
class MeasureTest {
    private static final long GIB = 1L << 30;
    private static final String NO_MEMORY_HELD = stat(0, 0, 0, 0, 0);

    @TempDir
    Path root;

    @BeforeEach
    void aCloudServer() {
        put("proc/meminfo", "MemTotal:       32100000 kB\nMemFree:        30000000 kB\nSUnreclaim:       290000 kB\nKReclaimable:     100000 kB\n");
        put("proc/zoneinfo", "Node 0, zone      DMA\n  pages free     3840\n        high     14\n    cpu: 0\n              high:  378\n"
                             + "Node 0, zone   Normal\n        high     30000\n");
        put("proc/sys/vm/min_free_kbytes", "67584\n");
        put("proc/sys/vm/watermark_scale_factor", "10\n");
        put("sys/fs/cgroup/memory.stat", "anon 600000000\nfile 900000000\nkernel 200000000\nsock 100000\n");
        slice("user.slice", 50_000_000L, NO_MEMORY_HELD);
        slice("system.slice", 80_000_000L, NO_MEMORY_HELD);
    }

    @Test
    void aCloudServer_getsTheLeastSharesAndItsOwnFigures() {
        assertThat(measured("memtotal")).as("MemTotal, down to 256 MiB").isEqualTo(122 * 256L * 1024 * 1024);
        assertThat(measured("L")).isEqualTo(3 * GIB / 2);
        assertThat(measured("S")).isEqualTo(GIB);
        assertThat(measured("reserve")).isEqualTo(GIB);
        assertThat(measured("arc_cap")).isZero();
        assertThat(measured("overlap")).isZero();
        assertThat(measured("watermark")).as("zone lines only, never a per-CPU line").isEqualTo(30_014L * pageSize());
        assertThat(measured("min_free_kbytes")).isEqualTo(67_584);
        assertThat(measured("watermark_scale_factor")).isEqualTo(10);
    }

    @Test
    void whatIsPrinted_passesCheckOnTheSameMachine() {
        var terms = Fixtures.write(root, "terms", measure().stdout());

        Asserts.oneInteger(TermsProgram.run("check", "--terms-file", terms.toString(), "--meminfo-file", root.resolve("proc/meminfo").toString()), "check");
    }

    @Test
    void memoryInUse_countsWithAQuarterOnTop_andTheCleanCacheDoesNot() {
        slice("user.slice", 9 * GIB, stat(3 * GIB, 2 * GIB, GIB / 2, GIB / 2, GIB));

        assertThat(measured("L")).as("9 - (3 + 2 - 0.5 - 0.5) - 1 = 4 GiB held, plus a quarter").isEqualTo(5 * GIB);
    }

    @Test
    void aShareIsRoundedUpToWholeGib() {
        slice("system.slice", 2 * GIB, NO_MEMORY_HELD);

        assertThat(measured("S")).as("2.5 GiB").isEqualTo(3 * GIB);
    }

    @Test
    void theReserve_isWhatTheKernelHoldsOutsideEveryCgroupAndTheZfsCache() {
        put("proc/meminfo", "MemTotal:       32100000 kB\nMemFree:        20000000 kB\nKReclaimable:     100000 kB\n");
        put("sys/fs/cgroup/memory.stat", "anon 1000000000\nfile 2000000000\nkernel 300000000\nsock 100000\n");

        assertThat(measured("reserve")).as("8.46 GiB held, plus a quarter").isEqualTo(11 * GIB);

        zfs("4294967296", "4294967296", "4294967296");
        assertThat(measured("reserve")).as("4 GiB of it is the ZFS cache: 4.46 GiB, plus a quarter").isEqualTo(6 * GIB);
    }

    @Test
    void zfs_booksTheLargestCache_andLeavesTheOverlapUnmeasured() {
        zfs("4294967296", "4294967296", "1000");

        assertThat(measured("arc_cap")).isEqualTo(4 * GIB);
        var terms = Fixtures.write(root, "terms", measure().stdout());
        Asserts.refused(TermsProgram.run("get", "overlap", "--terms-file", terms.toString()), 84, "terms-optional-absent", "overlap under ZFS");
    }

    @Test
    void zfsWithoutALimitOfItsOwn_isRefused_theAgentWouldOfferNothing() {
        zfs("0", "4294967296", "1000");

        Asserts.refused(measure(), 83, "measure-zfs", "zfs_arc_max 0");
    }

    @Test
    void aSliceThatDoesNotExist_holdsNothing() throws IOException {
        Files.delete(root.resolve("sys/fs/cgroup/user.slice/memory.current"));

        assertThat(measured("L")).isEqualTo(3 * GIB / 2);
    }

    @Test
    void aMachineTooSmall_isRefusedLikeCheck() {
        put("proc/meminfo", "MemTotal:        8000000 kB\nMemFree:         7000000 kB\nSUnreclaim:       290000 kB\nKReclaimable:     100000 kB\n");

        Asserts.refused(measure(), 83, "terms-q-small", "8 GB");
    }

    @Test
    void aFigureThatCannotBeRead_isRefused_neverGuessed() throws IOException {
        put("proc/sys/vm/min_free_kbytes", "many\n");
        Asserts.refused(measure(), 83, "measure-parse", "a word for a count");

        put("proc/sys/vm/min_free_kbytes", "67584\n");
        put("proc/zoneinfo", "Node 0, zone      DMA\n              high:  378\n");
        Asserts.refused(measure(), 83, "measure-parse", "no zone line");

        Files.delete(root.resolve("proc/zoneinfo"));
        Asserts.refused(measure(), 83, "measure-parse", "no zoneinfo");
    }

    private long measured(String term) {
        var terms = Fixtures.write(root, "terms", measure().stdout());
        var outcome = TermsProgram.run("get", term, "--terms-file", terms.toString());
        Asserts.oneInteger(outcome, "get " + term);
        return Long.parseLong(outcome.stdout().strip());
    }

    private TermsProgram.Outcome measure() {
        return TermsProgram.run("measure", "builder-1", "--root", root.toString());
    }

    /// The page size of the machine the test runs on, which is the one the program asks.
    private static long pageSize() {
        return Long.parseLong(TermsProgram.runWith(List.of("getconf", "PAGESIZE"), List.of()).stdout().strip());
    }

    private void zfs(String limit, String max, String size) {
        put("sys/module/zfs/parameters/zfs_arc_max", limit + "\n");
        put("proc/spl/kstat/zfs/arcstats", "name                            type data\nc_min                           4    1000\nc_max                           4    " + max + "\nsize                            4    " + size + "\n");
    }

    private void slice(String name, long current, String stat) {
        put("sys/fs/cgroup/" + name + "/memory.current", current + "\n");
        put("sys/fs/cgroup/" + name + "/memory.stat", stat);
    }

    private static String stat(long active, long inactive, long dirty, long writeback, long slab) {
        return "anon 12345\nfile_dirty " + dirty + "\nfile_writeback " + writeback + "\ninactive_file " + inactive + "\nactive_file " + active
               + "\nslab_reclaimable " + slab + "\n";
    }

    private void put(String path, String text) {
        try {
            Files.createDirectories(root.resolve(path).getParent());
            Files.writeString(root.resolve(path), text);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
