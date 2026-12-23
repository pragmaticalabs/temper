package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// The invariant (r4 §0 claims 1 and 4): exit 0 means stdout is exactly one integer (empty for `check`). Runs the real
/// program for EVERY integer command of r3 §1 as extended by C-WP9-TERMS, on a controller host and on a non-controller host.
class OneIntegerContractTest {
    static Stream<String> everyCommand() {
        return Commands.allStream();
    }

    static Stream<String> everyCommandOnANonControllerHost() {
        return Commands.validOnNonController();
    }

    @Test
    void commandSet_isTheR3SetPlusDiskFloorTheAgentNonHeapBoundAndGitMax() {
        assertThat(Commands.all()).hasSize(16 + 11 + 3 + 1 + 1).doesNotHaveDuplicates();
        assertThat(Commands.deriveCommands()).hasSize(11);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("everyCommand")
    void everyCommand_printsExactlyOneIntegerOnAControllerHost(String command, @TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.oneInteger(Commands.run(command, terms, meminfo), command);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("everyCommandOnANonControllerHost")
    void everyCommand_printsExactlyOneIntegerOnANonControllerHost(String command, @TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.nonController());
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.oneInteger(Commands.run(command, terms, meminfo), command);
    }

    @Test
    void check_printsNothing_andSchemaPrintsItsVersion(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        assertThat(Commands.run("check", terms, meminfo).stdout()).isEmpty();
        assertThat(TermsProgram.run("schema").stdout()).isEqualTo("1\n");
    }
}
