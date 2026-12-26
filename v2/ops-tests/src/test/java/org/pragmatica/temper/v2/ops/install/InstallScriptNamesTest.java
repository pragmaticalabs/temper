package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;


/// `temper-install` is one file that several lanes append subcommand blocks to, so a module-level name defined in two blocks silently rebinds: the later one wins for
/// every earlier reader (C-V275-R1: the tunnel's `CONTROLLER` and `ADDRESS` replaced temperd's, and 24, then 21, TemperdInstallTest cases failed after the stack merge).
/// The script's top-level assignments, functions and classes (Python `ast`, no execution) hold no name twice.
class InstallScriptNamesTest {
    static final Path SCRIPT = Path.of("..", "..", "ops", "v2", "install", "temper-install").toAbsolutePath().normalize();

    static final String SCAN = """
            import ast, sys, collections
            seen = collections.defaultdict(list)
            for node in ast.parse(open(sys.argv[1]).read()).body:
                names = []
                if isinstance(node, (ast.FunctionDef, ast.ClassDef)):
                    names = [node.name]
                elif isinstance(node, ast.Assign):
                    names = [n.id for t in node.targets for n in (t.elts if isinstance(t, ast.Tuple) else [t]) if isinstance(n, ast.Name)]
                elif isinstance(node, ast.AnnAssign) and isinstance(node.target, ast.Name):
                    names = [node.target.id]
                for n in names:
                    seen[n].append(node.lineno)
            for n, lines in sorted(seen.items()):
                if len(lines) > 1:
                    print("%s defined at lines %s" % (n, lines))
            """;

    /// the duplicate report of a script file (empty when none); the scan itself is exercised on a planted duplicate below
    static String duplicates(Path script) throws Exception {
        var p = HermeticProcess.start(new ProcessBuilder("/usr/bin/python3", "-I", "-c", SCAN, script.toString()).redirectErrorStream(true));
        var out = new String(p.getInputStream().readAllBytes());

        assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(p.exitValue()).as(out).isZero();

        return out;
    }

    @Test
    void noTopLevelNameIsDefinedTwiceInTemperInstall() throws Exception {
        assertThat(duplicates(SCRIPT)).as("a name defined in two subcommand blocks rebinds for the earlier block's readers").isEmpty();
    }

    @Test
    void theScanSeesADuplicateAssignmentAndADuplicateFunction(@org.junit.jupiter.api.io.TempDir Path work) throws Exception {
        var planted = work.resolve("planted");

        Files.writeString(planted, "CONTROLLER = '/srv'\nA, B = 1, 2\ndef f():\n    pass\nCONTROLLER = '127.0.0.1:8443'\ndef f():\n    pass\n");
        assertThat(duplicates(planted)).contains("CONTROLLER defined at lines [1, 5]").contains("f defined at lines [3, 6]").doesNotContain("A ").doesNotContain("B ");
    }
}
