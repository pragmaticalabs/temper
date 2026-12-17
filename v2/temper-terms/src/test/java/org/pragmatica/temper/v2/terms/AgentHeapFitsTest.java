package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// C-439 (#439): the agent's heap max + non-heap bound + margin must fit its MemoryMax, enforced where the unit's limits are derived. The shipped terms (A = 1610625081, the
/// figure on c14, c15, c16 and bigboy) give a heap that fits; a MemoryMax with no room for a heap beside the bound is refused 83 terms-heap-unfit, never rendered; and no A gives a
/// heap by a percentage of MemoryMax (the 75 % rule killed the agent 19 times on cloudbb-14, #439).
class AgentHeapFitsTest {
    private static final long MIB = 1L << 20;
    private static final long NON_HEAP_WITH_MARGIN = 576 * MIB;

    private static Path terms(Path dir, long memoryMax) {
        return Fixtures.write(dir, "terms", Fixtures.setField(Fixtures.CONTROLLER, "terms.A", "value", "value = " + memoryMax));
    }

    private static long derived(Path dir, long memoryMax, String command) {
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        return Long.parseLong(Commands.run(command, terms(dir, memoryMax), meminfo).stdout().trim());
    }

    @Test
    void theShippedTerms_giveAHeapThatFits(@TempDir Path dir) {
        var memoryMax = derived(dir, 1610625081L, "derive agent memory_max");
        var xmx = derived(dir, 1610625081L, "derive agent xmx");
        var nonHeap = derived(dir, 1610625081L, "derive agent non_heap");

        assertThat(nonHeap).isEqualTo(NON_HEAP_WITH_MARGIN);
        assertThat(xmx + nonHeap).isLessThanOrEqualTo(memoryMax);
        assertThat(xmx).as("a whole number of MiB, and not 75 % of MemoryMax").isEqualTo(960 * MIB).isLessThan(memoryMax * 3 / 4);
    }

    @ParameterizedTest(name = "MemoryMax = {0}")
    @ValueSource(longs = {512L * MIB, 576L * MIB, 577L * MIB - 1})
    void aMemoryMaxWithNoRoomForAHeapBesideTheBound_isRefused83HeapUnfit(long memoryMax, @TempDir Path dir) {
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.refused(Commands.run("derive agent xmx", terms(dir, memoryMax), meminfo), 83, "terms-heap-unfit", "MemoryMax=" + memoryMax);
    }

    @ParameterizedTest(name = "MemoryMax = {0}")
    @ValueSource(longs = {577L * MIB, 700L * MIB, 1024L * MIB, 1610625081L, 4096L * MIB})
    void everyMemoryMaxThatGivesAHeap_givesOneThatFits(long memoryMax, @TempDir Path dir) {
        var xmx = derived(dir, memoryMax, "derive agent xmx");

        assertThat(xmx + NON_HEAP_WITH_MARGIN).isLessThanOrEqualTo(memoryMax);
        assertThat(xmx % MIB).isZero();
        assertThat(memoryMax - xmx - NON_HEAP_WITH_MARGIN).as("the heap is the largest that fits").isLessThan(MIB);
    }
}
