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
import static org.junit.jupiter.api.Assumptions.assumeTrue;


/// C-V227-R1 item 3 (A6b): every uncaught failure ends 83 with ONE stderr line naming it, never a traceback and never rc 1. A caller
/// that treats 83 as "refused" and anything else as a crash must see 83 whatever broke: closed standard streams, a full or broken
/// stdout, an `OSError` or decode error no reader caught, a bug, an interrupt.
///
/// Mutations: a failure path that returns 1 (no catch-all); the catch-all that lets the traceback print; a stdout write that is not
/// flushed inside the guard (rc 120 at shutdown); a refusal that dies when stderr is closed.
class GateExitTest {
    @TempDir
    Path dir;

    GateFixture host;

    @BeforeEach
    void installedHost() throws Exception {
        host = new GateFixture(dir).installed();
    }

    private static void assertOneRefusalLine(GateFixture.Result result, String naming) {
        assertThat(result.rc()).as(result.err()).isEqualTo(83);
        assertThat(result.rc()).isNotEqualTo(1);
        assertThat(result.err()).startsWith("temper-gate: refuse 83 ").contains(naming).doesNotContain("Traceback");
        assertThat(result.err().strip().split("\n")).as("exactly one line").hasSize(1);
        assertThat(result.err()).endsWith("\n");
    }

    /// stdout closed: the check form has nothing it can say, so it does not say it passed.
    @Test
    void aClosedStdout_is83_oneLineNamingIt() throws Exception {
        assertOneRefusalLine(host.runWithClosed("1", "--check", "drift-read"), "stdout is closed");
    }

    @Test
    void aClosedStdin_onTheParseForm_is83_oneLineNamingIt() throws Exception {
        var result = GateFixture.launchClosed("0", List.of("python3", "-I", "-S", GateFixture.GATE.toString(), "--parse", "rows"));

        assertOneRefusalLine(result, "stdin is closed");
        assertThat(result.out()).isEmpty();
    }

    /// stderr closed: the line cannot be written, the code still says what happened.
    @Test
    void aClosedStderr_stillExits83_notOne() throws Exception {
        var result = GateFixture.launchClosed("2", List.of("python3", "-I", "-S", GateFixture.GATE.toString(), "--parse", "bogus"));

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.out()).isEmpty();
    }

    @Test
    void everyStandardStreamClosed_is83() throws Exception {
        var result = host.runWithClosed("012", "--check", "drift-read");

        assertThat(result.rc()).isEqualTo(83);
    }

    /// stdout that rejects the write (disk full): the write error is the gate's to report, not the interpreter's shutdown flush (rc 120).
    @Test
    void aStdoutThatCannotBeWritten_is83_oneLine() throws Exception {
        assumeTrue(Files.exists(Path.of("/dev/full")), "needs /dev/full (Linux)");
        var command = List.of("sh", "-c", "exec \"$@\" >/dev/full", "sh", "python3", "-I", GateFixture.HARNESS.toString(), host.gate().toString(), dir.toString(),
                              dir.resolve("systemctl").toString(), "4000", "root-as-self", "--check", "drift-read");
        var result = GateFixture.launch(command);

        assertOneRefusalLine(result, "stdout");
    }

    /// Something the reader did not catch: an `OSError`, a decode error, a bug, an interrupt. Each ends 83 with one line naming the kind.
    @ParameterizedTest
    @ValueSource(strings = {"oserror", "decode", "bug", "interrupt"})
    void anUncaughtFailure_is83_oneLineNamingIt(String kind) throws Exception {
        var names = List.of("OSError", "UnicodeDecodeError", "KeyError", "KeyboardInterrupt");
        var expected = names.get(List.of("oserror", "decode", "bug", "interrupt").indexOf(kind));
        var result = GateFixture.launch(List.of("python3", "-I", GateFixture.HARNESS.resolveSibling("gate_uncaught.py").toString(), host.gate().toString(), dir.toString(), kind));

        assertOneRefusalLine(result, expected);
        assertThat(result.out()).isEmpty();
    }
}
