package org.pragmatica.temper.v2.ops.gate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// The user manager's cgroup location has ONE definition (G4 fix round 1, A1; CTO ruling 2026-12-04): the data file
/// `ops/v2/gate/lib/user-manager-cgroup` (S0 C2(a): `temper.slice`), which `drift-read` reads now and the installer (G5) reads when
/// built. This test-time gate fails on that location as a literal in any other file of the gate's `lib`, so a second definition
/// cannot be copied into a script without this going red. The gate has its own failure input: the literal copied into `drift-read`.
class UserManagerLocationGateTest {
    private static final String DATA_FILE = "user-manager-cgroup";
    /// B4 F8: the location as a literal AND as a regular expression (`temper\\.slice`, `temper[.]slice`): the escaped form is a second definition.
    private static final List<Pattern> LITERALS = List.of(Pattern.compile("temper(\\\\?\\.|\\[\\.\\])slice"), Pattern.compile("user@"));

    /// The names of the files (by name, text) that hold the location as a literal: any file but the data file itself.
    static List<String> filesHoldingTheLocation(Map<String, String> files) {
        return files.entrySet()
                    .stream()
                    .filter(e -> !e.getKey().equals(DATA_FILE))
                    .filter(e -> LITERALS.stream().anyMatch(p -> p.matcher(e.getValue()).find()))
                    .map(Map.Entry::getKey)
                    .toList();
    }

    private static Map<String, String> gateLib() throws IOException {
        var files = new TreeMap<String, String>();

        try (Stream<Path> all = Files.list(GateScripts.LIB)) {
            for (var file : all.filter(Files::isRegularFile).toList()) {
                files.put(file.getFileName().toString(), Files.readString(file));
            }
        }
        return files;
    }

    @Test
    void theDataFile_holdsTheC2aLocationOfTheUidsManager() throws IOException {
        assertThat(Files.readString(GateScripts.LIB.resolve(DATA_FILE))).isEqualTo("/sys/fs/cgroup/temper.slice/user@{uid}.service\n");
    }

    @Test
    void noOtherFileOfTheGateLib_holdsTheLocation() throws IOException {
        var lib = gateLib();

        assertThat(lib).containsKeys(DATA_FILE, "drift-read");
        assertThat(filesHoldingTheLocation(lib)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"OWN = '/sys/fs/cgroup/temper.slice/user@%d.service'", "SLICE = 'temper.slice'", "UNIT = 'user@%d.service'"})
    void theLocationCopiedIntoDriftRead_isRed(String copied) throws IOException {
        var lib = new TreeMap<>(gateLib());

        lib.merge("drift-read", "\n" + copied + "\n", String::concat);

        assertThat(filesHoldingTheLocation(lib)).containsExactly("drift-read");
    }

    /// B4 F8 failure inputs: the regex forms of the location copied into `drift-read` (a `re.match` of the slice) are RED.
    @ParameterizedTest
    @ValueSource(strings = {"M = re.compile(r\"/(temper\\.slice|user\\.slice)(/|$)\")", "M = r'temper\\.slice'", "M = r'temper[.]slice'",
                            "M = r'/sys/fs/cgroup/temper\\.slice/user@%d\\.service'", "M = r'user@%d\\.service'"})
    void theLocationCopiedAsARegex_isRed(String copied) throws IOException {
        var lib = new TreeMap<>(gateLib());

        lib.merge("drift-read", "\n" + copied + "\n", String::concat);

        assertThat(filesHoldingTheLocation(lib)).containsExactly("drift-read");
    }

    @Test
    void driftRead_holdsTheSliceNameInNoForm_theDataFileHoldsItOnce() throws IOException {
        var text = Files.readString(GateScripts.DRIFT_READ);

        assertThat(Pattern.compile("temper(\\\\?\\.|\\[\\.\\])slice").matcher(text).find()).as("drift-read names the temper slice").isFalse();
    }

    @Test
    void theDataFileItself_isNotFlagged() {
        assertThat(filesHoldingTheLocation(Map.of(DATA_FILE, "/sys/fs/cgroup/temper.slice/user@{uid}.service\n"))).isEmpty();
    }

    @Test
    void driftRead_readsTheDataFile() throws IOException {
        assertThat(Files.readString(GateScripts.DRIFT_READ)).contains(DATA_FILE);
    }
}
