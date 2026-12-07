package org.pragmatica.temper.v2.ops.gate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// What a root gate script trusts from its caller (G4 fix round 1, A2 and A3): the interpreter ignores the caller's `PYTHON*`
/// environment and the site hooks (`python3 -IS`, design :3068), and a tool is looked up only in the gate's own `PATH`
/// (`/usr/sbin:/usr/bin`, design :3028), never in `/usr/local`, where a lesser uid may be able to write.
class GateClosureTest {
    static Stream<Arguments> scripts() {
        return Stream.of(Arguments.of("drift-read", GateScripts.DRIFT_READ));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("scripts")
    void theShebang_isPython3WithIsolatedModeAndNoSite(String name, Path script) throws IOException {
        assertThat(Files.readAllLines(script).get(0)).as(name).isEqualTo("#!/usr/bin/python3 -IS");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("scripts")
    void aModulePlantedOnPythonpath_isNotImported(String name, Path script) throws Exception {
        var dir = Files.createTempDirectory("planted");
        var marker = dir.resolve("marker");

        Files.writeString(dir.resolve("datetime.py"), "open(%s, 'w').write('imported')\n".formatted(pyString(marker)));
        var out = GateScripts.run(List.of(script.toString(), "an-argument-both-scripts-refuse"),
                                  Map.of("PYTHONPATH", dir.toString()));

        assertThat(marker).as(name + ": the planted module ran as root").doesNotExist();
        assertThat(out.rc()).as(out.err()).isEqualTo(83);
        assertThat(out.err()).contains("refused");
        Files.deleteIfExists(dir.resolve("datetime.py"));
        Files.deleteIfExists(dir);
    }

    @Test
    void aToolIsNeverLookedUpInUsrLocal_theGatesPathIsUsrSbinUsrBin() throws Exception {
        var dir = Files.createTempDirectory("harness");
        var harness = dir.resolve("harness.py");

        Files.writeString(harness, """
                import importlib.machinery, importlib.util, sys
                sys.dont_write_bytecode = True
                loader = importlib.machinery.SourceFileLoader("drift_read", sys.argv[1])
                m = importlib.util.module_from_spec(importlib.util.spec_from_loader("drift_read", loader))
                loader.exec_module(m)
                real = m.host_read
                def planted(path, kind="file"):
                    if kind == "exec" and path.startswith("/usr/local/"):
                        return m.Got(m.READ, path, None, "")
                    return real(path, kind)
                m.host_read = planted
                m.BIN = m.DEFAULT_BIN
                print(m.tool("find"))
                print(":".join(m.DEFAULT_BIN))
                """);
        var out = GateScripts.run(List.of("/usr/bin/python3", "-I", harness.toString(), GateScripts.DRIFT_READ.toString()), Map.of());

        assertThat(out.rc()).as(out.err()).isZero();
        assertThat(out.out().lines().toList()).hasSize(2);
        assertThat(out.out().lines().toList().get(0)).doesNotStartWith("/usr/local/");
        assertThat(out.out().lines().toList().get(1)).isEqualTo("/usr/sbin:/usr/bin");
        Files.deleteIfExists(harness);
        Files.deleteIfExists(dir);
    }

    /// C-BB-PLAN item 2: the reader of v1's controller.toml is gone. The needle is assembled so that this file does not hold it.
    /// Two forms of the name are not a reader and are allowed, each for a stated reason: the id `controller-hosts-read` of the dropped
    /// row (the DROPPED lists, the derive notes and the tests that pin the drop name it so as to refuse it), and the two places that keep
    /// the old reader's name as history or as a refusal (ALLOWED_HISTORY). Any other occurrence, in a name or in a content, is red.
    @Test
    void nothingOfTheGate_orOfItsTests_namesTheDroppedV1Reader() throws IOException {
        var needle = "controller" + "-hosts";
        var droppedId = needle + "-read";
        var gate = GateScripts.LIB.getParent();
        var tests = Path.of("src", "test", "java", "org", "pragmatica", "temper", "v2", "ops", "gate").toAbsolutePath();
        var found = new java.util.ArrayList<String>();

        for (var dir : List.of(gate, tests)) {
            try (Stream<Path> all = Files.walk(dir)) {
                for (var file : all.filter(Files::isRegularFile).toList()) {
                    var rel = dir.relativize(file).toString();
                    var content = new String(Files.readAllBytes(file), java.nio.charset.StandardCharsets.ISO_8859_1);

                    if (ALLOWED_HISTORY.stream().noneMatch(rel::startsWith)
                        && (file.getFileName().toString().replace(droppedId, "").contains(needle) || content.replace(droppedId, "").contains(needle))) {
                        found.add(file.toString());
                    }
                }
            }
        }

        assertThat(tests).isDirectory();
        assertThat(found).isEmpty();
    }

    /// The two allowed homes of the old reader's name besides the dropped row's id: the frozen copy of the r13j design rows (byte copies of a
    /// closed design, history; the derived rows next to them no longer hold the row) and RowsLintTest, which asserts that the old reader is
    /// not a read act (the name appears in the refusal it pins).
    private static final List<String> ALLOWED_HISTORY = List.of("rows/frozen-r13j/", "RowsLintTest.java");

    /// Importing drift-read through a harness leaves a `__pycache__` beside the source unless the harness opts out; the next test that walks
    /// `ops/v2` as text (GateLedgerFormTest) then dies on the bytecode (MalformedInput). Every load of drift-read in a harness must be preceded by that opt-out (as many opt-outs as loads, per file).
    @Test
    void everyHarnessThatLoadsDriftRead_writesNoBytecodeIntoTheSourceTree() throws IOException {
        var loads = "SourceFileLoader(\"drift" + "_read\"";
        var optsOut = "dont_write" + "_bytecode = True";
        var roots = List.of(Path.of("src", "test", "java", "org", "pragmatica", "temper", "v2", "ops", "gate").toAbsolutePath(),
                            Path.of("src", "test", "resources", "gate").toAbsolutePath());
        var missing = new java.util.ArrayList<String>();

        for (var dir : roots) {
            try (Stream<Path> all = Files.walk(dir)) {
                for (var file : all.filter(Files::isRegularFile).toList()) {
                    var text = Files.readString(file);

                    if (text.split(Pattern.quote(loads), -1).length > text.split(Pattern.quote(optsOut), -1).length) {
                        missing.add(file.getFileName().toString());
                    }
                }
            }
        }

        assertThat(missing).as("harnesses that import drift-read and leave a __pycache__ in ops/v2").isEmpty();
    }

    /// drift-read names the ledger grammar's source in ONE constant (B2 moves the source in the repo; whichever of the two changes merges
    /// second adapts that one line): a path literal for `ledger_form.py` anywhere else in the script is a second place to forget.
    @Test
    void driftReadNamesTheLedgerFormSourceInOneConstant() throws IOException {
        var text = Files.readString(GateScripts.DRIFT_READ);
        var literals = text.split(Pattern.quote("ledger_form.py\""), -1).length - 1;

        assertThat(literals).as("quoted ledger_form.py paths in drift-read").isEqualTo(1);
        assertThat(text).contains("LEDGER_FORM = LIB_DIR + \"/ledger_form.py\"");
    }

    /// A component that is a link is owned when the link is aether's OR the file it leads to is (the kernel's answer for both); the
    /// fixture cannot tell the two owners apart (every fake-root file is the runner's), so the owner lookup is planted. Kills "judge by
    /// the link only" (the red would name the file the link leads to) and "judge by the target only" (a link of aether's would not be seen).
    @Test
    void aLinkIsOwned_whenTheLinkOrItsTargetIsAethers_andTheRedNamesTheLink() throws Exception {
        var dir = Files.createTempDirectory("harness");
        var harness = dir.resolve("harness.py");

        Files.writeString(harness, """
                import importlib.machinery, importlib.util, sys, types
                sys.dont_write_bytecode = True
                loader = importlib.machinery.SourceFileLoader("drift_read", sys.argv[1])
                m = importlib.util.module_from_spec(importlib.util.spec_from_loader("drift_read", loader))
                loader.exec_module(m)
                LINK, TARGET = "/opt/x/link", "/opt/y/real"
                owners = {}
                def planted(path, kind):
                    return m.Got(m.READ, None, types.SimpleNamespace(st_uid=owners.get((path, kind), 0)), "")
                m.need_unless_gone = planted
                m.resolve = lambda p: TARGET if p == LINK else p
                m.as_uid_access = lambda subject, w, x: (set(), set())
                aether = m.Subject(m.AETHER, m.AETHER, (2002, 2002))
                owners = {(LINK, "lstat"): 0, (LINK, "stat"): 2002, (TARGET, "lstat"): 2002, (TARGET, "stat"): 2002}
                print("targetOwned", m.chain_hits(aether, [LINK], (), 2002)[0])
                owners = {(LINK, "lstat"): 2002, (LINK, "stat"): 0, (TARGET, "lstat"): 0, (TARGET, "stat"): 0}
                print("linkOwned", m.chain_hits(aether, [LINK], (), 2002)[0])
                """);
        var out = GateScripts.run(List.of("/usr/bin/python3", "-I", harness.toString(), GateScripts.DRIFT_READ.toString()), Map.of());

        assertThat(out.rc()).as(out.err()).isZero();
        assertThat(out.out().lines().toList()).containsExactly("targetOwned {'/opt/x/link': ('/opt/x/link', 'owned')}",
                                                               "linkOwned {'/opt/x/link': ('/opt/x/link', 'owned')}");
        Files.deleteIfExists(harness);
        Files.deleteIfExists(dir);
    }

    private static String pyString(Path path) {
        return "'" + path.toString().replace("\\", "\\\\").replace("'", "\\'") + "'";
    }
}
