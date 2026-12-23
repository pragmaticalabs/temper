package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// C-T1-FLOOR: a derive whose output is WRITTEN as a kernel or JVM limit (q: temper.slice memory.max; agent and temperd
/// memory_max, memory_min, xmx) is at least 1 MiB or refused 83 terms-too-small; a derive used only as admission capacity
/// (bmax, h_nominal, headroom_base: compared, never written) may print 0, because 0 admits nothing, which is loud and safe.
/// The class of each derive is in lane-t1d-facts (consumer cited per row); the pin below makes a new derive command fail
/// until it is classed.
///
/// The CTO's failure input "m = 1e-13" never reaches a derive: m is exact whole ppm and 1e-13 is refused 83 terms-m by every
/// file reader (MemoryBoundsAndReportingTest). The input that does reach a LIMIT derive is a closed sum that leaves q at 0 (vd2t1 F1: arc_cap + L + S + reserve + watermark == memtotal).
class DeriveFloorClassesTest {
    private static final long MIB = 1L << 20;
    private static final long BASELINE_MEMTOTAL = 67_108_864_000L;
    private static final long BASELINE_Q = 46_472_888_320L;
    private static final Set<String> LIMIT = Set.of("q", "agent memory_max", "agent xmx", "agent non_heap", "agent git_max",
                                                    "temperd memory_max", "temperd memory_min", "temperd xmx");
    private static final Set<String> CAPACITY = Set.of("bmax", "h_nominal", "headroom_base");

    private static final long BASELINE_RESERVE = 2_214_592_512L;

    /// A file whose q is exactly `q` (reserve moved, memtotal stays a 256 MiB multiple: C-SWITCH-R8).
    private static Path withQ(long q, Path dir) {
        var reserve = BASELINE_RESERVE + BASELINE_Q - q;
        return Fixtures.write(dir, "terms", Fixtures.setField(Fixtures.CONTROLLER, "terms.reserve", "value", "value = " + reserve));
    }

    @Test
    void everyDerive_isInExactlyOneClass() {
        var classed = new ArrayList<>(LIMIT);
        classed.addAll(CAPACITY);

        assertThat(classed).containsExactlyInAnyOrderElementsOf(Commands.DERIVE);
    }

    // ---- LIMIT class

    @ParameterizedTest(name = "q = {0}")
    @ValueSource(longs = {0L, 1L, 4096L, MIB - 1})
    void limitDerive_qBelow1MiB_isRefused83TermsTooSmall_neverPrinted(long q, @TempDir Path dir) {
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.refused(Commands.run("derive q", withQ(q, dir), meminfo), 83, "terms-too-small", "derive q with q=" + q);
    }

    @Test
    void limitDerive_qOf1MiB_isPrinted(@TempDir Path dir) {
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        assertThat(Commands.run("derive q", withQ(MIB, dir), meminfo).stdout()).isEqualTo(MIB + "\n");
    }

    // ---- CAPACITY class

    @Test
    void capacityDerive_hNominalOfZeroAndOfFewBytes_isPrinted(@TempDir Path dir) {
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());
        var zero = Fixtures.setField(Fixtures.CONTROLLER, "terms.A", "value", "value = " + BASELINE_Q);
        var few = Fixtures.setField(Fixtures.CONTROLLER, "terms.A", "value", "value = " + (BASELINE_Q - 5));

        assertThat(Commands.run("derive h_nominal", Fixtures.write(dir, "zero", zero), meminfo).stdout()).isEqualTo("0\n");
        assertThat(Commands.run("derive h_nominal", Fixtures.write(dir, "few", few), meminfo).stdout()).isEqualTo("5\n");
    }

    @Test
    void capacityDerive_headroomBaseOfZeroAndOfFewBytes_isPrinted(@TempDir Path dir) {
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());
        var zero = Fixtures.setField(Fixtures.CONTROLLER, "terms.reserve", "value", "value = " + BASELINE_MEMTOTAL);
        var few = Fixtures.setField(Fixtures.CONTROLLER, "terms.reserve", "value", "value = " + (BASELINE_MEMTOTAL - 7));

        assertThat(Commands.run("derive headroom_base", Fixtures.write(dir, "zero", zero), meminfo).stdout()).isEqualTo("0\n");
        assertThat(Commands.run("derive headroom_base", Fixtures.write(dir, "few", few), meminfo).stdout()).isEqualTo("7\n");
    }

    @Test
    void capacityDerive_bmaxOfZeroAndOfFewBytes_isPrinted(@TempDir Path dir) {
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());
        var zero = Fixtures.replace(Fixtures.CONTROLLER, "memtotal = " + BASELINE_MEMTOTAL, "memtotal = 0");
        var few = Fixtures.replace(Fixtures.CONTROLLER, "memtotal = " + BASELINE_MEMTOTAL, "memtotal = 268435456");

        assertThat(Commands.run("derive bmax", Fixtures.write(dir, "zero", zero), meminfo).stdout()).isEqualTo("0\n");
        assertThat(Commands.run("derive bmax", Fixtures.write(dir, "few", few), meminfo).stdout()).isEqualTo("201326592\n");
    }
}
