package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.pragmatica.temper.v2.agent.seam.Grammar;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.guard.ArcGuard;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.memory.MemInfo;
import org.pragmatica.temper.v2.agent.memory.MemoryStat;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// The parsers of kernel text (C-S2-HOSTREAD, fix list items 5 and 7): a line is read only when it has the kernel's shape, a
/// byte figure needs its unit and cannot overflow, and a table read that is cut short is refused, never read as a smaller
/// one.
class KernelTextParsersTest {
    private static final long LARGEST_KB = Long.MAX_VALUE / 1024;

    private static String message(Result<?> result) {
        return result.fold(cause -> cause.message(), value -> "success " + value);
    }

    /// The three byte keys the reserve reads, so a fixture under test is one line of a file that is otherwise whole.
    private static final String MEMINFO_REST = "MemTotal: 1 kB\nMemFree: 1 kB\nKReclaimable: 1 kB\n";
    private static final String ROOT_REST = "anon 1\nfile 1\nkernel 1\nsock 1\nslab_reclaimable 1\n";

    private static Result<Long> meminfo(String text, String key) {
        return MemInfo.memInfo(text).flatMap(info -> info.field(key));
    }

    private static Result<Long> stat(String text, String key) {
        return MemoryStat.memoryStat(HostPath.ROOT_MEMORY_STAT, text).flatMap(parsed -> parsed.field(key));
    }

    // --- memory.stat: a line is a key and a value, nothing more
    @Test
    void aMemoryStatLineWithAThirdColumnIsRefused() {
        assertThat(MemoryStat.memoryStat(HostPath.ROOT_MEMORY_STAT, "anon 12 extra\n" + ROOT_REST).isFailure()).isTrue();
    }

    @Test
    void aMemoryStatLineWithTwoColumnsIsRead() {
        assertThat(stat("anon 12\nfile 3\nkernel 1\nsock 1\nslab_reclaimable 1\n", "anon").unwrap()).isEqualTo(12L);
    }

    // --- meminfo: key, colon, number, optional kB
    @Test
    void aMeminfoKeyWithoutAColonIsRefused() {
        assertThat(MemInfo.memInfo("MemTotal 5 kB\nMemFree: 1 kB\nKReclaimable: 1 kB\n").isFailure()).isTrue();
        assertThat(MemInfo.memInfo("MemTotal 5\nMemFree: 1 kB\nKReclaimable: 1 kB\n").isFailure()).isTrue();
    }

    @Test
    void aMeminfoUnitOtherThanKbIsRefused() {
        assertThat(MemInfo.memInfo("MemTotal: 5 MB\nMemFree: 1 kB\nKReclaimable: 1 kB\n").isFailure()).isTrue();
    }

    @Test
    void aKbFigureIsReadInBytes() {
        assertThat(meminfo("MemTotal: 5 kB\nMemFree: 1 kB\nKReclaimable: 1 kB\n", "MemTotal").unwrap()).isEqualTo(5120L);
    }

    @Test
    void aByteKeyWithoutTheKbUnitMakesTheWholeFileUnreadableWhileACountKeyIsACount() {
        var text = "MemTotal: 65000\nHugePages_Total: 0\nMemFree: 1 kB\nKReclaimable: 1 kB\n";

        assertThat(message(MemInfo.memInfo(text))).startsWith("Malformed meminfo").contains("not a line of this file");
        assertThat(meminfo("HugePages_Total: 7\n" + MEMINFO_REST, "MemFree").unwrap()).isEqualTo(1024L);
    }

    @Test
    void aKbFigureThatOverflowsAsBytesIsRefused() {
        assertThat(MemInfo.memInfo("MemTotal: " + (LARGEST_KB + 1) + " kB\nMemFree: 1 kB\nKReclaimable: 1 kB\n").isFailure()).isTrue();
    }

    @Test
    void theLargestKbFigureThatFitsAsBytesIsRead() {
        assertThat(meminfo("MemTotal: " + LARGEST_KB + " kB\nMemFree: 1 kB\nKReclaimable: 1 kB\n", "MemTotal").unwrap()).isEqualTo(LARGEST_KB * 1024);
    }

    // --- memory.max: a number is a cap, anything else is not a cap
    @Test
    void aMemoryMaxThatIsNotANumberIsRefusedNotReadAsMax(@TempDir Path root) {
        var host = FakeHost.under(root).file(HostPath.CGROUP_MEMORY_MAX.in(Cgroups.QUEUE).unwrap(), "garbage\n");

        assertThat(message(Cgroups.cgroups(host.files()).memoryMax(Cgroups.QUEUE))).startsWith("Malformed memory.max");
    }

    // --- tables: a cut read and a missing field are unreadable
    @Test
    void aMemoryStatCutShortInItsLastLineIsUnreadable() {
        assertThat(message(MemoryStat.memoryStat(HostPath.ROOT_MEMORY_STAT, "anon 12\nslab_reclaimable 12"))).startsWith("Cannot read memory.stat");
    }

    @Test
    void aMeminfoCutShortInItsLastLineIsUnreadable() {
        assertThat(message(MemInfo.memInfo("MemTotal: 5 kB\nMemFree: 1 k"))).startsWith("Cannot read meminfo");
    }

    @Test
    void aRequiredFieldTheTableLacksIsUnreadable() {
        assertThat(message(stat("anon 1\n", "slab_reclaimable"))).startsWith("Cannot read memory.stat").contains("no field file");
        assertThat(message(meminfo("MemTotal: 5 kB\nMemFree: 1 kB\n", "KReclaimable"))).startsWith("Cannot read meminfo").contains("no field KReclaimable");
    }

    @Test
    void anArcstatsCutShortInItsSizeRowIsUnreadable(@TempDir Path root) {
        var host = FakeHost.under(root)
                           .file(HostPath.ARC_MAX.path(), "8192000\n")
                           .file(HostPath.ARCSTATS.path(), "name type data\nsize 4 4096");

        // the guard joins its two reads, so the cause arrives inside a composite
        assertThat(message(ArcGuard.read(host.files()))).contains("Cannot read arcstats: the last line is cut short");
    }

    // --- the failure inputs of the addendum, spelled out
    @Test
    void anArcstatsSizeRowWithAFourthColumnIsRefused(@TempDir Path root) {
        var host = FakeHost.under(root)
                           .file(HostPath.ARC_MAX.path(), "8192000\n")
                           .file(HostPath.ARCSTATS.path(),
                                 "13 1 0x01 123 33456 1234 5678\nname type data\nsize 4 100 extra\n");

        assertThat(ArcGuard.read(host.files()).isFailure()).isTrue();
    }

    @Test
    void anArcstatsSizeRowThatIsTheLastLineIsRead(@TempDir Path root) {
        var host = FakeHost.under(root)
                           .file(HostPath.ARC_MAX.path(), "8192000\n")
                           .file(HostPath.ARCSTATS.path(), "13 1 0x01 123 33456 1234 5678\nname type data\nhits 4 1\nsize 4 100\n");

        assertThat(ArcGuard.read(host.files()).unwrap().unwrap().size()).isEqualTo(100L);
    }

    @Test
    void aCountLineReadsAsItsNumberNotTimes1024() {
        assertThat(HostText.table(Grammar.MEMINFO, "HugePages_Total: 7\n" + MEMINFO_REST).flatMap(table -> table.plain("HugePages_Total")).unwrap())
                .isEqualTo(7L);
    }

    @Test
    void aCountIsNotReadAsBytesNorBytesAsACount() {
        var info = MemInfo.memInfo("HugePages_Total: 7\n" + MEMINFO_REST).unwrap();
        var table = HostText.table(Grammar.MEMINFO, "HugePages_Total: 7\n" + MEMINFO_REST).unwrap();

        assertThat(message(info.field("HugePages_Total"))).startsWith("Malformed meminfo");
        assertThat(message(table.plain("MemFree"))).startsWith("Malformed meminfo");
    }

    @Test
    void aMeminfoFigureWithAnUnknownUnitIsRefused() {
        assertThat(MemInfo.memInfo("MemFree: 5 xB\nMemTotal: 1 kB\nKReclaimable: 1 kB\n").isFailure()).isTrue();
    }

    @Test
    void aMeminfoWhoseLastLineIsARequiredKeyCutShortIsUnreadable() {
        assertThat(message(MemInfo.memInfo("MemTotal: 1 kB\nMemFree: 1 kB\nKReclaimable: 1 kB"))).startsWith("Cannot read meminfo");
    }

    @Test
    void aRepeatedKeyIsRefusedNotReadAsItsLastValue() {
        assertThat(message(MemoryStat.memoryStat(HostPath.ROOT_MEMORY_STAT, "anon 1\n" + ROOT_REST))).contains("a key is repeated");
    }
}
