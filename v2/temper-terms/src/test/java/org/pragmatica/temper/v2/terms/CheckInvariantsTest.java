package org.pragmatica.temper.v2.terms;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

/// #501 F2: `check` holds the invariant seed-host's check_terms refuses live (Q >= Q_min 8 GiB, S >= S_min), so a file that passes `check` is not refused later on a
/// live host (the #488 class). Failure input: v501a's mutant m3, a memtotal below the file's own budgets, passed `check` because check returned before computing Q.
/// Fixture budgets arc_cap + L + S + reserve + watermark = 20635975680, so 109 x 256 MiB (29259464704) leaves Q 8623489024 >= Q_min and 108 x 256 MiB
/// (28991029248) leaves Q 8355053568 < Q_min: the boundary sits within one 256 MiB step (memtotal is a 256 MiB floor, C-SWITCH-R8).
class CheckInvariantsTest {
    private static final long LOWEST_LAWFUL = 29_259_464_704L;
    private static final long STEP = 268_435_456L;

    private static Path file(Path dir, String name, String text) {
        return Fixtures.write(dir, name, text);
    }

    private static Path live(Path dir, long bytes) {
        return Fixtures.write(dir, "meminfo-" + bytes, Fixtures.meminfo(bytes / 1024, 1, 1));
    }

    private static String withMemtotal(long memtotal) {
        return Fixtures.replace(Fixtures.CONTROLLER, "memtotal = 67108864000", "memtotal = " + memtotal);
    }

    @Test
    void qAtTheLowestLawfulFloor_passesCheck(@TempDir Path dir) {
        Asserts.oneInteger(Commands.run("check", file(dir, "lawful", withMemtotal(LOWEST_LAWFUL)), live(dir, LOWEST_LAWFUL)), "check");
    }

    @Test
    void qOneStepBelowQmin_refusedTermsQSmall(@TempDir Path dir) {
        var memtotal = LOWEST_LAWFUL - STEP;

        Asserts.refused(Commands.run("check", file(dir, "low", withMemtotal(memtotal)), live(dir, memtotal)), 83, "terms-q-small", "check one step below Q_min");
    }

    @Test
    void m3MemtotalBelowItsOwnBudgets_refusedTermsQSmall(@TempDir Path dir) {
        var memtotal = 2_147_483_648L;

        Asserts.refused(Commands.run("check", file(dir, "m3", withMemtotal(memtotal)), live(dir, memtotal)), 83, "terms-q-small", "check m3");
    }

    @Test
    void sBelowSmin_refusedTermsSMin(@TempDir Path dir) {
        var text = Fixtures.replace(Fixtures.CONTROLLER, "value = 2147483648\nprovisional = true\nmeasured_in = \"none\"\nbasis = \"D724 guess\"",
                                    "value = 6442450944\nprovisional = true\nmeasured_in = \"none\"\nbasis = \"D724 guess\"");

        Asserts.refused(Commands.run("check", file(dir, "smin", text), live(dir, 67_108_864_000L)), 83, "terms-s-min", "check S < S_min");
    }
}
