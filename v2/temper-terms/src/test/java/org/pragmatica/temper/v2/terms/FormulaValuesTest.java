package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// One exact value per command, computed by hand from Fixtures' terms (every term distinct and non-round, so a formula off
/// by one term cannot print the same number):
///   q             = 67108864000 - 4294967296 - 8589934592 - 5368709120 - 2214592512 - 167772160 = 46472888320
///   bmax          = floor(0.75 * 67108864000)                                                   = 50331648000
///   h_nominal     = q - A = 46472888320 - 1610625081                                            = 44862263239
///   headroom_base = memtotal - reserve = 67108864000 - 2214592512                               = 64894271488
///   xmx(A)        = floor_MiB(1610625081 - git 512 MiB - 576 MiB non-heap bound and margin) = 448 MiB = 469762048
///   memory_max(A) = 1610625081 - git 536870912                                                  = 1073754169
///   non_heap      = (448 + 128) MiB                                                             = 603979776
///   f_t(C)        = floor_MiB(0.75 * 2500000000) = 1788 MiB                                     = 1874853888
class FormulaValuesTest {
    private static final Map<String, String> EXPECTED = Map.ofEntries(Map.entry("get memtotal", "67108864000"),
                                                                       Map.entry("get L", "8589934592"),
                                                                       Map.entry("get t_L", "3221225472"),
                                                                       Map.entry("get S", "5368709120"),
                                                                       Map.entry("get S_min", "2147483648"),
                                                                       Map.entry("get C", "2500000000"),
                                                                       Map.entry("get P", "1073742823"),
                                                                       Map.entry("get A", "1610625081"),
                                                                       Map.entry("get m_ppm", "250000"),
                                                                       Map.entry("get arc_cap", "4294967296"),
                                                                       Map.entry("get reserve", "2214592512"),
                                                                       Map.entry("get watermark", "167772160"),
                                                                       Map.entry("get min_free_kbytes", "67584"),
                                                                       Map.entry("get watermark_scale_factor", "10"),
                                                                       Map.entry("get disk_floor", "53687091200"),
                                                                       Map.entry("get provisional_count", "8"),
                                                                       Map.entry("derive q", "46472888320"),
                                                                       Map.entry("derive bmax", "50331648000"),
                                                                       Map.entry("derive h_nominal", "44862263239"),
                                                                       Map.entry("derive headroom_base", "64894271488"),
                                                                       Map.entry("derive agent memory_max", "1073754169"),
                                                                       Map.entry("derive agent xmx", "469762048"),
                                                                       Map.entry("derive agent non_heap", "603979776"),
                                                                       Map.entry("derive agent git_max", "536870912"),
                                                                       Map.entry("derive temperd memory_max", "2500000000"),
                                                                       Map.entry("derive temperd memory_min", "2500000000"),
                                                                       Map.entry("derive temperd xmx", "1874853888"),
                                                                       Map.entry("live total", "67108864000"),
                                                                       Map.entry("live free", "12641974272"),
                                                                       Map.entry("live kreclaimable", "2401280"));

    static Stream<Arguments> expectedValues() {
        return EXPECTED.entrySet().stream().map(e -> Arguments.of(e.getKey(), e.getValue()));
    }

    @Test
    void everyCommandWithAValue_hasAnExpectedRow() {
        var withValue = Commands.all().stream().filter(c -> !c.equals("check") && !c.equals("schema")).toList();

        assertThat(EXPECTED.keySet()).containsExactlyInAnyOrderElementsOf(withValue);
    }

    @ParameterizedTest(name = "{0} = {1}")
    @MethodSource("expectedValues")
    void command_printsItsFormulaValue(String command, String expected, @TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        assertThat(Commands.run(command, terms, meminfo).stdout()).isEqualTo(expected + "\n");
    }

    @ParameterizedTest(name = "m = {0} -> {1} ppm")
    @MethodSource("marginsInPpm")
    void mPpm_isTheMarginInWholePartsPerMillion(String m, String ppm, @TempDir Path dir) {
        var text = Fixtures.replace(Fixtures.CONTROLLER, "m=0.25", "m=" + m).replace("value = 0.25", "value = " + m);
        var terms = Fixtures.write(dir, "terms", text);

        assertThat(Commands.run("get m_ppm", terms, dir.resolve("unused")).stdout()).isEqualTo(ppm + "\n");
    }

    static Stream<Arguments> marginsInPpm() {
        return Stream.of(Arguments.of("0.25", "250000"),
                         Arguments.of("0.1", "100000"),
                         Arguments.of("0.123456", "123456"),
                         Arguments.of("0.0", "0"),
                         Arguments.of("1.5", "1500000"));
    }

    @Test
    void derive_followsTheTermsItReads_notTheFixture(@TempDir Path dir) {
        var text = Fixtures.setField(Fixtures.CONTROLLER, "terms.watermark", "value", "value = 167772161");
        var terms = Fixtures.write(dir, "terms", text);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        assertThat(Commands.run("derive q", terms, meminfo).stdout()).isEqualTo("46472888319\n");
    }
}
