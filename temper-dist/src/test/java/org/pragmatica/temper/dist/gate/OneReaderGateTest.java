package org.pragmatica.temper.dist.gate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// The one-reader rule (G4 fix round 1, STRUCTURAL; third time the class was found: S0A, lockout r13, G4). Every host read in
/// `drift-read` and `controller-hosts` goes through ONE function per script, `host_read`, which answers read / absent / unreadable.
/// This test-time gate scans both script texts and fails on any path probe, bare open, directory listing, link or stat read, or
/// OSError handler outside that function, so a read that merges "unreadable" into "absent" cannot be added without this going red.
/// The gate has its own failure inputs: the same probe added anywhere else is flagged, and inside the reader it is not.
class OneReaderGateTest {
    private static final String READER = "def host_read(";
    private static final List<Pattern> BANNED = List.of(Pattern.compile("os\\.path\\.(exists|isdir|isfile|islink|lexists)\\b"),
                                                        Pattern.compile("(?<![\\w.])open\\("),
                                                        Pattern.compile("listdir\\("),
                                                        Pattern.compile("except\\s+OSError"),
                                                        Pattern.compile("except\\s+\\(?\\s*(FileNotFoundError|PermissionError|NotADirectoryError)"),
                                                        Pattern.compile("os\\.(readlink|lstat|stat|scandir|walk)\\("),
                                                        Pattern.compile("os\\.open\\([^\\n]*O_RDONLY"));

    /// The lines outside `host_read` (and not comment lines) that carry a banned token, as `line: text`.
    static List<String> sitesOutsideTheReader(String script) {
        var lines = script.split("\n", -1);
        var found = new ArrayList<String>();
        var inReader = false;

        for (int i = 0; i < lines.length; i++) {
            var line = lines[i];

            if (line.startsWith(READER)) {
                inReader = true;
                continue;
            }
            if (inReader && !line.isBlank() && !Character.isWhitespace(line.charAt(0))) {
                inReader = false;
            }
            if (inReader || line.stripLeading().startsWith("#")) {
                continue;
            }
            for (var banned : BANNED) {
                if (banned.matcher(line).find()) {
                    found.add((i + 1) + ": " + line.strip());
                    break;
                }
            }
        }
        return found;
    }

    private static long readers(String script) {
        return script.lines().filter(l -> l.startsWith(READER)).count();
    }

    static Stream<Arguments> scripts() {
        return Stream.of(Arguments.of("drift-read", GateScripts.DRIFT_READ), Arguments.of("controller-hosts", GateScripts.CONTROLLER_HOSTS));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("scripts")
    void everyHostRead_goesThroughTheOneReader(String name, Path script) throws IOException {
        var text = Files.readString(script);

        assertThat(readers(text)).as(name + " defines exactly one host_read").isEqualTo(1);
        assertThat(sitesOutsideTheReader(text)).as(name + ": host reads outside host_read").isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("scripts")
    void aProbeAddedOutsideTheReader_isRed(String name, Path script) throws IOException {
        var text = Files.readString(script);
        var before = sitesOutsideTheReader(text).size();
        var sneaked = text + "\n\ndef sneaked(path):\n    return os.path.exists(path)\n";

        assertThat(sitesOutsideTheReader(sneaked)).hasSize(before + 1);
        assertThat(sitesOutsideTheReader(sneaked)).last().asString().contains("os.path.exists(path)");
    }

    @ParameterizedTest
    @ValueSource(strings = {"os.path.exists(x)", "os.path.isdir(x)", "os.path.isfile(x)", "os.path.islink(x)", "os.path.lexists(x)",
                            "open(x)", "with open(x) as f:", "os.listdir(x)", "listdir(x)", "except OSError:", "except OSError as e:",
                            "except FileNotFoundError:", "except (PermissionError, X):", "os.readlink(x)", "os.lstat(x)", "os.stat(x)",
                            "os.open(x, os.O_RDONLY)"})
    void everyBannedForm_isFlaggedOutsideTheReader_andNotInside(String form) {
        var outside = "import os\ndef other():\n    " + form + "\n";
        var inside = "import os\ndef host_read(path):\n    " + form + "\n\ndef after():\n    pass\n";

        assertThat(sitesOutsideTheReader(outside)).as(form).hasSize(1);
        assertThat(sitesOutsideTheReader(inside)).as(form + " inside the reader").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"reopen(x)", "self.open(x)", "os.fdopen(fd)", "x.exists()", "stat.S_ISREG(m)", "# os.path.exists(x)"})
    void aLookAlike_isNotFlagged(String form) {
        assertThat(sitesOutsideTheReader("def other():\n    " + form + "\n")).as(form).isEmpty();
    }

    @Test
    void theReaderEndsAtTheNextTopLevelLine() {
        var text = "def host_read(path):\n    os.path.exists(path)\n\n    return 1\nx = os.path.exists(1)\n";

        assertThat(sitesOutsideTheReader(text)).containsExactly("5: x = os.path.exists(1)");
    }
}
