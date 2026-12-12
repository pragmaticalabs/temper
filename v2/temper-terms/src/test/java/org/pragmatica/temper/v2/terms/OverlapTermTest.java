package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// `overlap` (C17): the one OPTIONAL term. Present, `get overlap` prints its byte count; absent, it exits 84 `terms-optional-absent`
/// with nothing on stdout (a caller tells "not measured yet" from a refusal by the code alone, and the unknown overlap stays the
/// reserve guard's upper bound); a present but malformed block is a `terms-schema` refusal, never read as absent. The term is a
/// byte count and takes no part in the closed sum, so no derive moves with it.
class OverlapTermTest {
    private static final String BLOCK = """

        [terms.overlap]
        value = 1234567890
        provisional = true
        measured_in = "S0"
        basis = "C17 2026-12-12: reclaimable-slab share of ARC dnode+dbuf+bonus+hdr"
        """;

    private static String withOverlap() {
        return Fixtures.CONTROLLER.replace("\n[drift]", BLOCK + "\n[drift]");
    }

    private static Path terms(Path dir, String text) {
        return Fixtures.write(dir, "terms", text);
    }

    private static Path meminfo(Path dir) {
        return Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());
    }

    @Test
    void aPresentOverlap_isPrintedAsOneInteger(@TempDir Path dir) {
        var outcome = Commands.run("get overlap", terms(dir, withOverlap()), meminfo(dir));

        Asserts.oneInteger(outcome, "get overlap");
        assertThat(outcome.stdout()).isEqualTo("1234567890\n");
    }

    @Test
    void anAbsentOverlap_exits84_withNothingOnStdout(@TempDir Path dir) {
        var outcome = Commands.run("get overlap", terms(dir, Fixtures.CONTROLLER), meminfo(dir));

        Asserts.refused(outcome, 84, "terms-optional-absent", "get overlap");
    }

    @Test
    void anAbsentOverlap_leavesEveryOtherCommandUnchanged(@TempDir Path dir) {
        Asserts.oneInteger(Commands.run("get reserve", terms(dir, Fixtures.CONTROLLER), meminfo(dir)), "get reserve");
        Asserts.oneInteger(Commands.run("check", terms(dir, Fixtures.CONTROLLER), meminfo(dir)), "check");
    }

    @Test
    void aPresentOverlap_isCountedProvisional_andMovesNoDerive(@TempDir Path dir) {
        var plain = terms(dir, Fixtures.CONTROLLER);
        var meminfo = meminfo(dir);
        var before = Commands.run("derive q", plain, meminfo).stdout();
        var count = Commands.run("get provisional_count", plain, meminfo).stdout();
        var with = terms(dir, withOverlap());

        assertThat(Commands.run("get provisional_count", with, meminfo).stdout()).isEqualTo(Long.parseLong(count.strip()) + 1 + "\n");
        assertThat(Commands.run("derive q", with, meminfo).stdout()).isEqualTo(before);
        Asserts.oneInteger(Commands.run("check", with, meminfo), "check");
    }

    @Test
    void aZeroOverlap_isAValue_notAbsent(@TempDir Path dir) {
        var text = Fixtures.replace(withOverlap(), "value = 1234567890", "value = 0");

        assertThat(Commands.run("get overlap", terms(dir, text), meminfo(dir)).stdout()).isEqualTo("0\n");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"value = -1", "value = \"7\"", "value = 1.5", "value = true", "value = 9223372036854775808"})
    void aMalformedOverlapValue_isRefused83TermsSchema(String line, @TempDir Path dir) {
        var text = Fixtures.replace(withOverlap(), "value = 1234567890", line);

        Asserts.refused(Commands.run("get overlap", terms(dir, text), meminfo(dir)), 83, "terms-schema", "get overlap with " + line);
    }

    @Test
    void anOverlapBlockMissingAField_isRefused83TermsSchema_notReadAsAbsent(@TempDir Path dir) {
        var text = Fixtures.replace(withOverlap(), "provisional = true\nmeasured_in = \"S0\"\nbasis = \"C17", "measured_in = \"S0\"\nbasis = \"C17");

        Asserts.refused(Commands.run("get overlap", terms(dir, text), meminfo(dir)), 83, "terms-schema", "get overlap");
    }

    @Test
    void anOverlapBlockWithAnUnknownKey_isRefused83TermsSchema(@TempDir Path dir) {
        var text = withOverlap().replace("value = 1234567890", "value = 1234567890\nextra = 1");

        Asserts.refused(Commands.run("get overlap", terms(dir, text), meminfo(dir)), 83, "terms-schema", "get overlap");
    }

    @Test
    void aTermsFileThatIsAbsent_isRefused83_notExit84(@TempDir Path dir) {
        Asserts.refused(Commands.run("get overlap", dir.resolve("no-such-terms"), meminfo(dir)), 83, "terms-absent", "get overlap");
    }
}
