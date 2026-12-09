package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// C-SWITCH-R8: a terms file stores a memory floor (a multiple of 256 MiB), not a byte-exact measurement, so boot-to-boot page jitter cannot
/// trip the drop check. Enforcer: the parser refuses a memtotal that is not a multiple of 268435456 (83 terms-schema); the drop check is unchanged.
/// Inputs are the ruled ones: cloudbb-14 live 32853483520 after a power cycle, its floored file 32749125632, its old byte-exact file 32853487616.
class MemtotalFloorTest {
    private static final long FLOORED = 32_749_125_632L;
    private static final long BYTE_EXACT = 32_853_487_616L;
    private static final long C14_LIVE = 32_853_483_520L;
    private static final long GIB = 1L << 30;

    private static Path file(Path dir, long memtotal) {
        return Fixtures.write(dir, "terms-" + memtotal, Fixtures.replace(Fixtures.CONTROLLER, "memtotal = 67108864000", "memtotal = " + memtotal));
    }

    private static Path live(Path dir, long bytes) {
        return Fixtures.write(dir, "meminfo-" + bytes, Fixtures.meminfo(bytes / 1024, 1, 1));
    }

    @Test
    void c14LiveAfterPowerCycle_againstFlooredFile_passesCheck(@TempDir Path dir) {
        Asserts.oneInteger(Commands.run("check", file(dir, FLOORED), live(dir, C14_LIVE)), "check");
    }

    @Test
    void liveOneGiBBelowFlooredFile_refused82(@TempDir Path dir) {
        Asserts.refused(Commands.run("check", file(dir, FLOORED), live(dir, FLOORED - GIB)), 82, "memtotal-drop", "check");
    }

    @Test
    void fileCarryingByteExactMemtotal_refusedAtParse83(@TempDir Path dir) {
        var terms = file(dir, BYTE_EXACT);
        var meminfo = live(dir, C14_LIVE + 8192);

        Asserts.refused(Commands.run("check", terms, meminfo), 83, "terms-schema", "check");
        Asserts.refused(Commands.run("get memtotal", terms, meminfo), 83, "terms-schema", "get memtotal");
        Asserts.refused(Commands.run("derive q", terms, meminfo), 83, "terms-schema", "derive q");
    }

    @Test
    void memtotalOneBelowAndOneAboveAMultiple_refusedAtParse83(@TempDir Path dir) {
        var meminfo = live(dir, 1L << 40);

        Asserts.refused(Commands.run("check", file(dir, FLOORED - 1), meminfo), 83, "terms-schema", "floor-1");
        Asserts.refused(Commands.run("check", file(dir, FLOORED + 1), meminfo), 83, "terms-schema", "floor+1");
    }
}
