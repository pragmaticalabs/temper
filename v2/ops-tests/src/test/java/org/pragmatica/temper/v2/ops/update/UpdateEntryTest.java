package org.pragmatica.temper.v2.ops.update;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// Enforcers ARG (parse_sha), ENTRY (check_invocation) and ENV (check_env) of `ops/v2/install/temper-update`: what is refused before the script reads or writes anything.
class UpdateEntryTest {
    static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    @TempDir
    Path tmp;

    @Test
    void theScriptRunsIsolatedItsShebangIsPython3MinusI() throws Exception {
        assertThat(Files.readAllLines(UpdateFixture.SCRIPT).get(0)).as("<<the shebang: isolated mode, so PYTHON*, the cwd and user site never reach a root run>>").isEqualTo("#!/usr/bin/python3 -I");
    }

    static Stream<Arguments> badArguments() {
        return Stream.of(arguments((Object) new String[] {}),
                       arguments((Object) new String[] {SHA, SHA}),
                       arguments((Object) new String[] {SHA, "extra"}),
                       arguments((Object) new String[] {""}),
                       arguments((Object) new String[] {"main"}),
                       arguments((Object) new String[] {SHA.substring(1)}),
                       arguments((Object) new String[] {SHA + "0"}),
                       arguments((Object) new String[] {SHA.toUpperCase()}),
                       arguments((Object) new String[] {SHA + ";id"}),
                       arguments((Object) new String[] {"$(id)" + SHA.substring(5)}),
                       arguments((Object) new String[] {"`id`" + SHA.substring(4)}),
                       arguments((Object) new String[] {SHA + "\n"}),
                       arguments((Object) new String[] {SHA + "\nid"}),
                       arguments((Object) new String[] {SHA + " x"}),
                       arguments((Object) new String[] {" " + SHA}),
                       arguments((Object) new String[] {SHA.substring(0, 20) + " " + SHA.substring(21)}),
                       arguments((Object) new String[] {"g123456789abcdef0123456789abcdef01234567"}));
    }

    @ParameterizedTest
    @MethodSource("badArguments")
    void anyOtherArgumentThanOneFortyHexShaIsRefusedBeforeAnyRead(String[] args) throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var r = fx.run(args);

        assertThat(r.rc()).as("<<bad argument rc>> %s", r.out()).isEqualTo(2);
        assertThat(r.out()).as("<<bad argument says usage>>").contains("usage: temper-update");
        assertThat(fx.root.resolve("var/lib/temper-update")).as("<<bad argument touched nothing>>").doesNotExist();
        assertThat(fx.log("tools.log")).as("<<bad argument ran no tool>>").isEmpty();
    }

    @Test
    void aScriptRunFromAnyPathButTheInstalledOneIsRefused() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var copy = Files.createDirectories(tmp.resolve("elsewhere")).resolve("temper-update");

        Files.copy(fx.entry(), copy);

        var r = fx.runAs(copy, Map.of(), fx.main());

        assertThat(r.rc()).as("<<other path rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<other path says why>>").contains("not as the installed");
        assertThat(fx.log("tools.log")).as("<<other path ran no tool>>").isEmpty();
    }

    @Test
    void aSymlinkedEntrypointIsRefused() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var real = tmp.resolve("real-temper-update");

        Files.move(fx.entry(), real);
        Files.createSymbolicLink(fx.entry(), real);

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<symlinked entry rc>> %s", r.out()).isEqualTo(3);
        assertThat(fx.log("tools.log")).as("<<symlinked entry ran no tool>>").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/usr/local/lib/temper-v2/install", "/usr/local/lib/temper-v2", "/usr/local/lib", "/usr"})
    void aGroupWritableDirectoryAboveTheEntrypointIsRefused(String dir) throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.addMode(fx.hostPath(dir), java.nio.file.attribute.PosixFilePermission.GROUP_WRITE);

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<group-writable %s rc>> %s", dir, r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<group-writable names the directory>>").contains("group/other-writable");
        assertThat(fx.log("tools.log")).as("<<group-writable ran no tool>>").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/usr/local/lib/temper-v2/install", "/usr/local/lib/temper-v2/install/temper-update", "/usr/local"})
    void aDirectoryOrFileNotOwnedByTheTrustedUidIsRefused(String path) throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.foreign(path);

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<foreign %s rc>> %s", path, r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<foreign owner says so>>").contains("not the trusted uid");
        assertThat(fx.log("tools.log")).as("<<foreign owner ran no tool>>").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PYTHONPATH", "PYTHONHOME", "PYTHONSTARTUP", "LD_PRELOAD", "LD_LIBRARY_PATH", "BASH_ENV", "ENV", "GIT_DIR"})
    void anInheritedVariableThatChangesWhatRootRunsIsRefused(String name) throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var r = fx.runWithEnv(Map.of(name, "/tmp/evil"), fx.main());

        assertThat(r.rc()).as("<<%s rc>> %s", name, r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<%s named>>", name).contains(name);
        assertThat(fx.log("tools.log")).as("<<%s ran no tool>>", name).isEmpty();
    }

    @Test
    void aPathOtherThanTheFixedOneIsRefused() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var r = fx.runWithEnv(Map.of("PATH", "/tmp/evil:" + UpdateFixture.FIXED_PATH), fx.main());

        assertThat(r.rc()).as("<<other PATH rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<other PATH says so>>").contains("PATH");
        assertThat(fx.log("tools.log")).as("<<other PATH ran no tool>>").isEmpty();
    }

    /// the one function that starts a process is `run`: no shell, no os.system/exec/popen anywhere else in the script
    @Test
    void onlyRunStartsProcessesAndNoShellIsEverUsed() throws Exception {
        var scan = """
                import ast, sys
                tree = ast.parse(open(sys.argv[1]).read())
                bad = []
                for fn in [n for n in ast.walk(tree) if isinstance(n, ast.FunctionDef)]:
                    for n in ast.walk(fn):
                        if isinstance(n, ast.Attribute) and isinstance(n.value, ast.Name) and (n.value.id == 'subprocess' or (n.value.id == 'os' and (n.attr in ('system', 'popen', 'spawnv', 'fork', 'execv', 'execve', 'execvp') or n.attr.startswith('exec')))):
                            if fn.name != 'run':
                                bad.append('%s uses %s.%s' % (fn.name, n.value.id, n.attr))
                        if isinstance(n, ast.keyword) and n.arg == 'shell':
                            bad.append('%s passes shell=' % fn.name)
                print('\\n'.join(bad))
                """;
        var p = HermeticProcess.start(new ProcessBuilder("/usr/bin/python3", "-I", "-c", scan, UpdateFixture.SCRIPT.toString()).redirectErrorStream(true));
        var out = new String(p.getInputStream().readAllBytes());

        assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(p.exitValue()).as("<<scan ran>> %s", out).isZero();
        assertThat(out.strip()).as("<<only run() starts a process>>").isEmpty();
    }
}
