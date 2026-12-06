package org.pragmatica.temper.v2.ops.gate;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// drift-read's own functions, one by one, with the host planted by hand (G4 B4 round 1, the mutation matrix). Each check in
/// `gate/drift_read_gaps.py` pins a branch the whole-run tests could not reach: a tool's failure answers, a parser's guard, a
/// refusal. A check is red when the branch it names is removed (the matrix records which mutant each one kills).
class DriftReadGapTest {
    private static final Path CHECKS = Path.of("src", "test", "resources", "gate", "drift_read_gaps.py").toAbsolutePath();

    static Stream<String> checks() throws Exception {
        var out = run("--list");

        assertThat(out.rc()).as(out.err()).isZero();

        return out.out().lines().filter(l -> !l.isBlank());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("checks")
    void theFunctionAnswersAsItsGuardRequires(String check) throws Exception {
        var out = run(check);

        assertThat(out.rc()).as(out.out() + out.err()).isZero();
        assertThat(out.out().strip()).isEqualTo("OK");
    }

    private static GateScripts.Out run(String argument) throws Exception {
        return GateScripts.run(List.of("/usr/bin/python3", "-I", CHECKS.toString(), GateScripts.DRIFT_READ.toString(), argument), Map.of());
    }
}
