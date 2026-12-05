package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// Fix round 1, items 11 and 12 (CTO fixlist-s2-t00000000001-r1): no memory bound is printed as 0 or below 1 MiB (a margin that is not
/// whole ppm is never rounded to one), and every failure, including one the program meets while reporting, exits 82 or 83
/// with a reason. Failure inputs: m = 1e-13; A = 0; a closed stdout; an overlong MemTotal line.
class MemoryBoundsAndReportingTest {
    private static final long MIB = 1L << 20;

    // ---- item 11: m is whole ppm exactly

    @ParameterizedTest(name = "m = {0}")
    @ValueSource(strings = {"1e-13", "0.1234560000005", "0.0000005", "0.2500000001"})
    void aMarginThatIsNotWholePpm_isRefused83TermsM_byEveryFileReader(String m, @TempDir Path dir) {
        var text = Fixtures.replace(Fixtures.CONTROLLER, "m=0.25", "m=" + m).replace("value = 0.25", "value = " + m);
        var terms = Fixtures.write(dir, "terms", text);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        for (var command : List.of("get m_ppm", "check", "get L")) {
            Asserts.refused(Commands.run(command, terms, meminfo), 83, "terms-m", "m=" + m + " / " + command);
        }
    }

    // ---- item 11: a memory bound is at least 1 MiB

    static Stream<Arguments> tooSmall() {
        return Stream.of(Arguments.of("terms.A", 0L, List.of("derive agent memory_max", "derive agent xmx")),
                         Arguments.of("terms.A", MIB - 1, List.of("derive agent memory_max", "derive agent xmx")),
                         Arguments.of("terms.A", MIB, List.of("derive agent xmx")),
                         Arguments.of("terms.A", 1398101L, List.of("derive agent xmx")),
                         Arguments.of("terms.C", 0L, List.of("derive temperd memory_max", "derive temperd memory_min", "derive temperd xmx")),
                         Arguments.of("terms.C", MIB - 1, List.of("derive temperd memory_max", "derive temperd memory_min", "derive temperd xmx")),
                         Arguments.of("terms.C", MIB, List.of("derive temperd xmx")));
    }

    @ParameterizedTest(name = "{0} = {1}")
    @MethodSource("tooSmall")
    void aMemoryBoundBelow1MiB_isRefused83TermsTooSmall_neverPrintedAs0(String term, long value, List<String> commands, @TempDir Path dir) {
        var text = Fixtures.setField(Fixtures.CONTROLLER, term, "value", "value = " + value);
        var terms = Fixtures.write(dir, "terms", text);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        for (var command : commands) {
            Asserts.refused(Commands.run(command, terms, meminfo), 83, "terms-too-small", term + "=" + value + " / " + command);
        }
    }

    @Test
    void theSmallestBounds_areStillPrinted(@TempDir Path dir) {
        var agent = Fixtures.setField(Fixtures.CONTROLLER, "terms.A", "value", "value = 1398102");
        var terms = Fixtures.write(dir, "terms", agent);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        assertThat(Commands.run("derive agent xmx", terms, meminfo).stdout()).isEqualTo(MIB + "\n");
        assertThat(Commands.run("derive agent memory_max", terms, meminfo).stdout()).isEqualTo("1398102\n");

        var exactly = Fixtures.write(dir, "exact", Fixtures.setField(Fixtures.CONTROLLER, "terms.C", "value", "value = " + MIB));

        assertThat(Commands.run("derive temperd memory_max", exactly, meminfo).stdout()).isEqualTo(MIB + "\n");
    }

    // ---- item 12: every failure is a refusal with a reason

    private static TermsProgram.Outcome withClosed(String redirect, String... args) {
        return TermsProgram.runWith(List.of("sh", "-c", "exec \"$@\" " + redirect, "sh", "python3", "-I", TermsProgram.script().toString()),
                                    List.of(args));
    }

    @Test
    void aClosedStdout_isRefused83_notATraceback() {
        var outcome = withClosed(">&-", "schema");

        assertThat(outcome.exit()).as("exit, stderr=" + outcome.stderr()).isEqualTo(83);
        assertThat(outcome.stderr()).startsWith("temper-terms: refused internal:").doesNotContain("Traceback");
    }

    @Test
    void aClosedStderr_stillExits83OnARefusal() {
        var outcome = withClosed("2>&-", "bogus");

        assertThat(outcome.exit()).as("exit").isEqualTo(83);
        assertThat(outcome.stdout()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"live total", "live free", "live kreclaimable"})
    void anOverlongMemTotalLine_isRefused83MeminfoParse(String command, @TempDir Path dir) {
        var meminfo = Fixtures.write(dir, "meminfo", "MemTotal: " + "9".repeat(4400) + " kB\nMemFree: 1 kB\nKReclaimable: 1 kB\n");
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);

        Asserts.refused(Commands.run(command, terms, meminfo), 83, "meminfo-parse", command);
    }

    @Test
    void anOverlongMemTotalLine_isRefused83MeminfoParse_byDerive(@TempDir Path dir) {
        var meminfo = Fixtures.write(dir, "meminfo", "MemTotal: " + "9".repeat(4400) + " kB\nMemFree: 1 kB\nKReclaimable: 1 kB\n");
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);

        Asserts.refused(Commands.run("derive q", terms, meminfo), 83, "meminfo-parse", "derive q");
    }
}
