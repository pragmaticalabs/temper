package org.pragmatica.temper.dist.gate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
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
    @Test
    void nothingOfTheGate_orOfItsTests_namesTheDroppedV1Reader() throws IOException {
        var needle = "controller" + "-hosts";
        var gate = GateScripts.LIB.getParent();
        var tests = Path.of("src", "test", "java", "org", "pragmatica", "temper", "dist", "gate").toAbsolutePath();
        var found = new java.util.ArrayList<String>();

        for (var dir : List.of(gate, tests)) {
            try (Stream<Path> all = Files.walk(dir)) {
                for (var file : all.filter(Files::isRegularFile).toList()) {
                    if (file.getFileName().toString().contains(needle) || new String(Files.readAllBytes(file), java.nio.charset.StandardCharsets.ISO_8859_1).contains(needle)) {
                        found.add(file.toString());
                    }
                }
            }
        }

        assertThat(tests).isDirectory();
        assertThat(found).isEmpty();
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
