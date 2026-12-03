package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// A command or term outside r3 §1's set is refused (usage, 83), with nothing on stdout: the program has no command that
/// prints a default, a list, or a second number. `disk_floor` is a term of the file but not of the command set (GUESS-1).
class UsageRefusedTest {
    static Stream<Arguments> badCommandLines() {
        return Stream.of(Arguments.of(List.of()),
                         Arguments.of(List.of("frobnicate")),
                         Arguments.of(List.of("get")),
                         Arguments.of(List.of("get", "disk_floor")),
                         Arguments.of(List.of("get", "Q")),
                         Arguments.of(List.of("get", "m")),
                         Arguments.of(List.of("get", "L", "S")),
                         Arguments.of(List.of("derive")),
                         Arguments.of(List.of("derive", "agent")),
                         Arguments.of(List.of("derive", "temperd")),
                         Arguments.of(List.of("derive", "agent", "memory_min")),
                         Arguments.of(List.of("derive", "temperd", "bogus")),
                         Arguments.of(List.of("derive", "q", "extra")),
                         Arguments.of(List.of("derive", "headroom")),
                         Arguments.of(List.of("live")),
                         Arguments.of(List.of("live", "all")),
                         Arguments.of(List.of("live", "total", "free")),
                         Arguments.of(List.of("check", "now")),
                         Arguments.of(List.of("schema", "1")),
                         Arguments.of(List.of("--help")),
                         Arguments.of(List.of("get", "L", "--bogus", "x")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("badCommandLines")
    void badCommandLine_isRefused83Usage(List<String> words) {
        Asserts.refused(TermsProgram.run(words.toArray(String[]::new)), 83, "usage", String.valueOf(words));
    }

    @Test
    void optionWithoutItsValue_isRefused83Usage() {
        Asserts.refused(TermsProgram.run("get", "L", "--terms-file"), 83, "usage", "dangling --terms-file");
        Asserts.refused(TermsProgram.run("live", "total", "--meminfo-file"), 83, "usage", "dangling --meminfo-file");
    }

    @Test
    void optionsThatDoNotApply_areRefused83Usage(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.refused(TermsProgram.run("schema", "--terms-file", terms.toString()), 83, "usage", "schema --terms-file");
        Asserts.refused(TermsProgram.run("live", "total", "--terms-file", terms.toString(), "--meminfo-file", meminfo.toString()), 83, "usage", "live --terms-file");
        Asserts.refused(TermsProgram.run("get", "L", "--meminfo-file", meminfo.toString(), "--terms-file", terms.toString()), 83, "usage", "get --meminfo-file");
    }

    @Test
    void repeatedOption_isRefused83Usage(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);

        Asserts.refused(TermsProgram.run("get", "L", "--terms-file", terms.toString(), "--terms-file", terms.toString()), 83, "usage", "twice");
    }

    @Test
    void noRefusalEverPrintsOnStdout() {
        assertThat(TermsProgram.run("frobnicate").stdout()).isEmpty();
    }
}
