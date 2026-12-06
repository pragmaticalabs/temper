package org.pragmatica.temper.v2.ops.gate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// The one-reader rule (CTO, 2026-12-04; found three times: S0A, lockout, G4): every host read in `temper-gate` goes through
/// one function returning read or absent, and refusing (83) when unreadable. Two halves: a text gate over the script that
/// fails on any host-read call or `OSError` handler outside the reader's marked region, and one behaviour test for the reader's
/// "absent" and "unreadable" outcomes (before, several merged the two into one). The per-site tests of the cgroup, `/proc`,
/// `login.defs` and `systemctl show --user` reads went with the gate's Host reader (section 13.4 refactor): the kept reads are
/// `/etc/passwd`, `memory.max`, `/proc/1/limits` and the system `FragmentPath`, each covered in [GateActTest].
class GateReaderTest {
    static final Pattern FORBIDDEN = Pattern.compile("os\\.path\\.(exists|isdir|isfile|islink|lexists)\\b"
                                                     + "|(?<![\\w.])open\\("
                                                     + "|\\b(listdir|scandir)\\("
                                                     + "|\\bos\\.(open|fdopen|stat|lstat|fstat|walk|readlink|access)\\("
                                                     + "|\\.(read_text|read_bytes|is_file|is_dir|exists)\\("
                                                     + "|\\bsubprocess\\.(run|Popen|call|check_output|check_call)\\("
                                                     + "|\\bexcept\\b[^\\n]*\\b(OSError|IOError|EnvironmentError|"
                                                     + "FileNotFoundError|PermissionError|IsADirectoryError|"
                                                     + "NotADirectoryError|ProcessLookupError)\\b"
                                                     + "|\\bexcept\\s*:|\\bexcept\\s+\\(?(Base)?Exception\\b");

    @TempDir
    Path dir;

    GateFixture host;

    @BeforeEach
    void quietHost() throws Exception {
        host = new GateFixture(dir);
    }

    /// Every line of `script` outside the reader's `READER-BEGIN` .. `READER-END` region that matches [#FORBIDDEN].
    static List<String> offenders(String script) {
        var found = new ArrayList<String>();
        var inside = false;
        var lines = script.split("\n", -1);

        for (var i = 0; i < lines.length; i++) {
            if (lines[i].contains("READER-BEGIN")) inside = true;
            if (!inside && FORBIDDEN.matcher(lines[i]).find()) found.add("line " + (i + 1) + ": " + lines[i].strip());
            if (lines[i].contains("READER-END")) inside = false;
        }

        return found;
    }

    @Test
    void noHostReadOrOSErrorHandlerSitsOutsideTheReader() throws Exception {
        assertThat(offenders(Files.readString(GateFixture.GATE))).as("host reads outside the one reader").isEmpty();
    }

    @Test
    void theReaderRegionIsOneMarkedBlockHoldingHostRead() throws Exception {
        var script = Files.readString(GateFixture.GATE);
        var begin = script.indexOf("READER-BEGIN");
        var end = script.indexOf("READER-END");

        assertThat(script.indexOf("READER-BEGIN", begin + 1)).as("one begin marker").isEqualTo(-1);
        assertThat(script.indexOf("READER-END", end + 1)).as("one end marker").isEqualTo(-1);
        assertThat(begin).isPositive();
        assertThat(end).isGreaterThan(begin);
        assertThat(script.substring(begin, end)).contains("def host_read(");
    }

    @ParameterizedTest
    @ValueSource(strings = {"os.path.exists('/x')", "os.path.isdir('/x')", "os.path.isfile('/x')", "os.path.islink('/x')",
                            "os.path.lexists('/x')", "open('/x')", "os.listdir('/x')", "os.scandir('/x')", "os.open('/x', 0)",
                            "os.walk('/x')", "os.stat('/x')", "pathlib.Path('/x').read_text()", "subprocess.run(['x'])"})
    void aHostReadAddedElsewhere_failsTheTextGate(String call) throws Exception {
        var script = Files.readString(GateFixture.GATE) + "\n\ndef sneaky():\n    return " + call + "\n";

        assertThat(offenders(script)).as(call).anyMatch(l -> l.endsWith("return " + call));
    }

    @ParameterizedTest
    @ValueSource(strings = {"except OSError:", "except OSError as e:", "except (OSError, ValueError) as e:",
                            "except FileNotFoundError:", "except (ProcessLookupError, ValueError):", "except Exception:",
                            "except:"})
    void anOSErrorHandlerAddedElsewhere_failsTheTextGate(String handler) throws Exception {
        var script = Files.readString(GateFixture.GATE) + "\n\ndef sneaky():\n    try:\n        pass\n    " + handler + "\n        pass\n";

        assertThat(offenders(script)).as(handler).anyMatch(l -> l.endsWith(handler));
    }

    @Test
    void aHostReadInsideTheReader_isNotFlagged() throws Exception {
        var script = Files.readString(GateFixture.GATE).replaceFirst("(?m)^.*READER-BEGIN.*$", "$0\n    os.path.exists('/x')");

        assertThat(offenders(script)).isEmpty();
    }

    // ---- races and malformed reads

    @ParameterizedTest
    @CsvSource({"open-esrch,state=absent", "read-esrch,state=absent", "open-eio,state=refuse 83", "read-eio,state=refuse 83"})
    void aReadThatFailsMidway_isAbsentOnlyWhenTheThingIsGone(String raceCase, String expected) throws Exception {
        var result = host.installed().races(raceCase);

        assertThat(result.err()).isEmpty();
        assertThat(result.out().strip()).isEqualTo(expected);
    }
}
