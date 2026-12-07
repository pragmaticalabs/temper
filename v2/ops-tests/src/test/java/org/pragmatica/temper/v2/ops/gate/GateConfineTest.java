package org.pragmatica.temper.v2.ops.gate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// C-V227-R1 item 4 (A3, pre-existing): the one path the gate builds from a rows field is `<cgroup root>/<slice>/memory.max`. Its confinement is a
/// CHECK in `memory_max_path`: the path joined from the field stays directly under the fixed root, and the field matches the id grammar; else 83.
/// Through the whole gate the id grammar of the `bound:` regex already refuses these inputs (a pin: [GateActTest#aBoundTheOneGrammarRefuses_is83]); here the function
/// is called directly, so each half of the check is the one thing that refuses.
///
/// Mutations: the joined-path half dropped; the id half dropped; the check turned into an `assert` (not run under -O); the bound read without it.
class GateConfineTest {
    @TempDir
    Path dir;

    GateFixture host;

    @BeforeEach
    void quietHost() throws Exception {
        host = new GateFixture(dir);
    }

    private String confine(String name) throws Exception {
        var result = GateFixture.launch(List.of("python3", "-I", GateFixture.HARNESS.resolveSibling("gate_confine.py").toString(), host.gate().toString(), dir.toString(), name));

        return result.out().strip() + (result.err().isBlank() ? "" : " [stderr: " + result.err().strip().split("\n")[result.err().strip().split("\n").length - 1] + "]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"..", "../x", "a/../..", "../../etc", "/etc", "/", "a/b", "a/..", ""})
    void aFieldThatEscapesTheRoot_is83_asTheJoinedPathCheck(String name) throws Exception {
        assertThat(confine(name)).as(name).startsWith("refuse 83 slice ").contains("escapes " + "/sys/fs/cgroup");
    }

    @ParameterizedTest
    @ValueSource(strings = {"-x", ".hidden", "a b", "a\tb", "a:b"})
    void aFieldOutsideTheIdGrammarThatStaysUnderTheRoot_is83_asTheAlphabetCheck(String name) throws Exception {
        assertThat(confine(name)).as(name).startsWith("refuse 83 slice ").contains("is not an id");
    }

    @ParameterizedTest
    @ValueSource(strings = {"user.slice", "system.slice", "a", "a..b", "Z9._-x"})
    void anIdInTheGrammar_givesThePathUnderTheRoot(String name) throws Exception {
        assertThat(confine(name)).isEqualTo("path=sys/fs/cgroup/" + name + "/memory.max");
    }

    @Test
    void theBoundIsReadThroughTheCheckedPath_notAHandJoinedOne() throws Exception {
        var gate = Files.readString(GateFixture.GATE);

        assertThat(gate).contains("memory_max_path(env, m.group(1))");
        assertThat(gate).doesNotContain("\"%s/%s/memory.max\"");
        assertThat(gate).as("a check, not an assert").doesNotContain("assert ");
    }
}
