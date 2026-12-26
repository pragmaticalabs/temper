package org.pragmatica.temper.v2.ops.gate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;


/// C-V227-R1 item 1 (A1): root executes only code it reads from root-owned files no other user can write, and never from a bytecode cache.
/// The enforcer is the gate itself, before any lib code runs; the install layout is what the check verifies, not what makes it hold.
///
/// Failure inputs, each 83 (or never executed): a `.pyc` planted in `lib/__pycache__` ([#aPlantedBytecodeCache_isNeverExecuted]); a `lib/` or
/// `ledger_form.py` group- or other-writable ([#aWritableLibDirectoryOrSource_is83_namingThePath]); a lib not owned by root
/// ([#aLibNotOwnedByRoot_is83_namingThePath]); a symlinked lib or source; an absent or unparseable source. The load site is
/// pinned in text ([#theGateHasOneLoadSiteOfLibCode_throughTheCheckedReader]).
///
/// Mutations: the ownership check skipped; the writable check skipped (directory, source); bytecode allowed (the import system back);
/// the lib checked after it runs.
class GateLibTest {
    private static final String CHECK_OK = "temper-gate: check drift-read ok\n";

    @TempDir
    Path dir;

    GateFixture host;

    @BeforeEach
    void installedHost() throws Exception {
        host = new GateFixture(dir).installed();
    }

    private Path source() {
        return host.lib().resolve("ledger_form.py");
    }

    private static void chmod(Path path, String mode) throws IOException {
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(mode));
    }

    private void assertRefusedBeforeAnyLibCode(GateFixture.Result result, Path named) {
        assertThat(result.rc()).as(result.err()).isEqualTo(83);
        assertThat(result.err()).startsWith("temper-gate: refuse 83 ").contains(named.toString());
        assertThat(result.err().strip().split("\n")).as("one line").hasSize(1);
        assertThat(result.err()).doesNotContain("Traceback");
        assertThat(result.out()).doesNotContain("PWNED-FROM-PYC").doesNotContain("ok");
    }

    /// The control: an untouched lib passes the check, so every refusal below is the lib's doing.
    @Test
    void theUntouchedLib_passesTheCheck() throws Exception {
        var result = host.run("--check", "drift-read");

        assertThat(result.err()).isEmpty();
        assertThat(result.out()).isEqualTo(CHECK_OK);
        assertThat(result.rc()).isZero();
    }

    /// A cache entry carrying the real source's mtime and size ("timestamp"), or no source check at all ("unchecked-hash"), is what Python's import
    /// system loads. The planted module prints PWNED-FROM-PYC when it runs: the gate must neither run it nor let it change the verdict.
    @ParameterizedTest
    @ValueSource(strings = {"timestamp", "unchecked-hash"})
    void aPlantedBytecodeCache_isNeverExecuted(String mode) throws Exception {
        var planted = GateFixture.launch(List.of("python3", "-I", GateFixture.HARNESS.resolveSibling("plant_pyc.py").toString(), source().toString(), mode));
        var control = GateFixture.launch(List.of("python3", "-I", "-S", "-c", "import sys; sys.path.insert(0, sys.argv[1]); import ledger_form", host.lib().toString()));

        assertThat(planted.rc()).as(planted.err()).isZero();
        assertThat(control.out()).as("the control: an ordinary import runs the planted cache").contains("PWNED-FROM-PYC");
        var result = host.run("--check", "drift-read");

        assertThat(result.out()).as("the gate never ran the cache").doesNotContain("PWNED-FROM-PYC");
        assertThat(result.err()).isEmpty();
        assertThat(result.out()).as("and the verdict is the source's").isEqualTo(CHECK_OK);
        assertThat(result.rc()).isZero();
    }

    @ParameterizedTest
    @CsvSource({"lib,rwxrwxr-x", "lib,rwxr-xrwx", "lib,rwxrwxrwx", "source,rw-rw-r--", "source,rw-r--rw-", "source,rw-rw-rw-"})
    void aWritableLibDirectoryOrSource_is83_namingThePath(String which, String mode) throws Exception {
        var target = which.equals("lib")
                     ? host.lib()
                     : source();

        chmod(target, mode);
        var result = host.run("--check", "drift-read");

        assertRefusedBeforeAnyLibCode(result, target);
        assertThat(result.err()).contains("writable");
    }

    /// C-V227-R1-Q (2): every directory from the gate's lib up to the top of the walk (`/` installed, the fixture root here) is root-owned and not group- or
    /// other-writable: a writable ancestor lets `lib/` be renamed away and another put in its place. `gate` is the gate's own directory, `mid` the one above it,
    /// `top` the top of the walk itself.
    @ParameterizedTest
    @CsvSource({"gate,rwxrwxr-x", "gate,rwxr-xrwx", "mid,rwxrwxr-x", "mid,rwxr-xrwx", "top,rwxrwxr-x", "top,rwxr-xrwx"})
    void aWritableAncestor_is83_namingThePath(String which, String mode) throws Exception {
        var target = switch (which) {
            case "gate" -> host.gateTree;
            case "mid" -> host.gateTree.getParent();
            default -> dir;
        };

        chmod(target, mode);
        var result = host.run("--check", "drift-read");

        assertRefusedBeforeAnyLibCode(result, target);
        assertThat(result.err()).startsWith("temper-gate: refuse 83 " + target + " is group- or other-writable");
    }

    /// The walk's top is part of the contract: a lib that is not under it is refused (the control reads the same file with the fixture root as the top).
    @Test
    void aLibOutsideTheTopOfTheWalk_is83() throws Exception {
        var harness = GateFixture.HARNESS.resolveSibling("gate_lib_top.py").toString();
        var control = GateFixture.launch(List.of("python3", "-I", harness, host.gate().toString(), dir.toString(), dir.toString()));
        var outside = GateFixture.launch(List.of("python3", "-I", harness, host.gate().toString(), dir.toString(), dir.resolve("etc").toString()));

        assertThat(control.out().strip()).as(control.err()).isEqualTo("state=read");
        assertThat(outside.out().strip()).as(outside.err()).isEqualTo("refuse 83 " + source() + " is not under " + dir.resolve("etc"));
    }

    @Test
    void aLibNotOwnedByRoot_is83_namingThePath() throws Exception {
        host.libOwnedByRoot = false;
        var result = host.run("--check", "drift-read");

        assertRefusedBeforeAnyLibCode(result, dir);
        assertThat(result.err()).startsWith("temper-gate: refuse 83 " + dir + " is not owned by root");
    }

    /// The refusal comes before the lib runs: a writable lib holding a planted cache prints nothing.
    @Test
    void aWritableLibHoldingAPlantedCache_isRefusedBeforeAnythingRuns() throws Exception {
        var planted = GateFixture.launch(List.of("python3", "-I", GateFixture.HARNESS.resolveSibling("plant_pyc.py").toString(), source().toString(), "timestamp"));

        assertThat(planted.rc()).as(planted.err()).isZero();
        chmod(host.lib(), "rwxrwxr-x");
        assertRefusedBeforeAnyLibCode(host.run("--check", "drift-read"), host.lib());
    }

    @Test
    void aSymlinkedLibSource_is83() throws Exception {
        var moved = dir.resolve("ledger_form.real");

        Files.move(source(), moved);
        Files.createSymbolicLink(source(), moved);
        assertRefusedBeforeAnyLibCode(host.run("--check", "drift-read"), source());
    }

    @Test
    void aSymlinkedLibDirectory_is83() throws Exception {
        var moved = host.gateTree.resolve("lib.real");

        Files.move(host.lib(), moved);
        Files.createSymbolicLink(host.lib(), moved);
        assertRefusedBeforeAnyLibCode(host.run("--check", "drift-read"), host.lib());
    }

    /// A directory or a FIFO under the source's name (owner and mode fine): refused as not a regular file before anything is read, so a FIFO never blocks the gate.
    @ParameterizedTest
    @ValueSource(strings = {"directory", "fifo"})
    void aLibSourceThatIsNotARegularFile_is83(String kind) throws Exception {
        Files.delete(source());
        if (kind.equals("directory")) {
            Files.createDirectory(source());
            chmod(source(), "rwxr-xr-x");
        } else {
            HermeticProcess.start(HermeticProcess.builder("mkfifo", "-m", "644", source().toString()).inheritIO()).waitFor();
        }
        var result = host.run("--check", "drift-read");

        assertRefusedBeforeAnyLibCode(result, source());
        assertThat(result.err()).contains("is not a regular file");
    }

    @Test
    void anAbsentLibSource_is83_neverATraceback() throws Exception {
        Files.delete(source());
        assertRefusedBeforeAnyLibCode(host.run("--check", "drift-read"), source());
    }

    @Test
    void aLibSourceThatIsNotPython_is83_oneLine_neverATraceback() throws Exception {
        Files.writeString(source(), "def (\n");
        chmod(source(), "rw-r--r--");
        var result = host.run("--check", "drift-read");

        assertThat(result.rc()).as(result.err()).isEqualTo(83);
        assertThat(result.err()).startsWith("temper-gate: refuse 83 ").contains("SyntaxError");
        assertThat(result.err().strip().split("\n")).hasSize(1);
        assertThat(result.err()).doesNotContain("Traceback");
    }

    /// The load site of lib code is one, and it is the checked reader: no import statement, no `sys.path` entry, no import machinery, one `exec`
    /// of source the reader returned. A second way in (the import system, with its bytecode cache) fails here.
    @Test
    void theGateHasOneLoadSiteOfLibCode_throughTheCheckedReader() throws Exception {
        var lines = Files.readAllLines(GateFixture.GATE).stream().filter(l -> !l.stripLeading().startsWith("#")).toList();
        var loads = new ArrayList<String>();
        var function = "";

        for (var line : lines) {
            if (line.startsWith("def ")) function = line.substring(4, line.indexOf('('));
            if (Pattern.compile("(?<![\\w.])(exec|eval|compile|__import__)\\(|\\bimportlib\\b|\\bsys\\.path\\b|^(import|from) ledger_form").matcher(line).find()) {
                loads.add(function + ": " + line.strip());
            }
        }

        assertThat(loads).hasSize(1);
        assertThat(loads.getFirst()).startsWith("load_ledger_form: ").contains("exec(compile(");
        assertThat(String.join("\n", lines)).contains("host_read(CODE, ").doesNotContain("dont_write_bytecode");
    }
}
