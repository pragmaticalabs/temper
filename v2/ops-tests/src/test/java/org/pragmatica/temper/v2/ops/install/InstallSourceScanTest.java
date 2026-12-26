package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper-install` has ONE effect channel, root-io (C-V269-R3; plan section 3: never a second writer). Three rounds of a section scan were beaten, so the scan is no longer
/// a section: `install-scan/scan_install.py` parses the WHOLE file with `python3 -I -B` and the stdlib `ast` and checks EVERY node, fail-closed. A Name or Attribute LOAD
/// must be on an allowlist (a callable passed as a value loads its name as a call does), `os`/`open`/`getattr`/`exec`/`eval`/`compile`/`importlib`/`subprocess` are never
/// referencable, and exactly one function, `rio`, may reference `subprocess`. There is no marker and no boundary: the comment lines stay, and a moved marker changes nothing.
/// Every probe is PLANTED into the real script (after `SUBCOMMANDS = {}`, with the free names the probes use bound as parameters of a dummy function), so a red is the
/// scan's verdict on that form and not an unbound name.
class InstallSourceScanTest {
    static final Path SCANNER = Path.of("src", "test", "resources", "install-scan", "scan_install.py").toAbsolutePath();
    static final String ANCHOR = "\n\n# ==== BEGIN subcommand: controller, terms";
    static final String FREE = "def zz_free(ctx, d, x, y, z, c, p, q, f, w, r, o, fns, zf, fh, name, argv):\n    pass\n\n";

    @TempDir
    Path tmp;

    /// What the scanner prints for `content`: violation lines, then `nodes=<n>`.
    List<String> scan(byte[] content) throws Exception {
        var file = Files.write(tmp.resolve("scanned-" + System.nanoTime() + ".py"), content);
        var process = HermeticProcess.start(new ProcessBuilder("python3", "-I", "-B", SCANNER.toString(), file.toString()).redirectErrorStream(true));
        var out = new String(process.getInputStream().readAllBytes());

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).as("<<the scanner finished>>").isTrue();
        assertThat(process.exitValue()).as("<<the scanner ran>> " + out).isZero();
        return out.lines().toList();
    }

    List<String> scan(String content) throws Exception {
        return scan(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    static List<String> violations(List<String> lines) {
        return lines.subList(0, lines.size() - 1);
    }

    static String script() throws Exception {
        return Files.readString(InstallFixture.SCRIPT);
    }

    /// the real script with `code` planted at module level
    static String planted(String code) throws Exception {
        var script = script();
        var mutated = script.replace(ANCHOR, "\n\n" + FREE + code + "\n" + ANCHOR);

        assertThat(mutated).as("<<the anchor is in the script>>").isNotEqualTo(script);
        return mutated;
    }

    @Test
    void theRealScriptIsGreen() throws Exception {
        var lines = scan(script());

        assertThat(violations(lines)).as("<<the whole file passes: this is the control every red below is measured against>>").isEmpty();
        assertThat(Long.parseLong(lines.getLast().substring("nodes=".length()))).as("<<the scan really read the file>>").isGreaterThan(1000);
    }

    /// The 45 probes of the v269d review of #269 at 64bd05d7b (B1 and B2 beat the scan there), less the three pure-read controls below.
    static Stream<Arguments> probes() {
        return Stream.of(
                         Arguments.of("p01-open-aliased-then-called", "w = open; w('/etc/x','w')"),
                         Arguments.of("p02-from-import-alias", "from os import remove as r\nr('/x')"),
                         Arguments.of("p03-getattr-os-remove", "getattr(os, 'remove')('/x')"),
                         Arguments.of("p04-importlib-import-module", "importlib.import_module('os')"),
                         Arguments.of("p05-exec", "exec('x')"),
                         Arguments.of("p06-eval", "eval('x')"),
                         Arguments.of("p07-compile", "compile('x','y','exec')"),
                         Arguments.of("p08-lambda-opening-a-file", "f = lambda p: open(p,'w')"),
                         Arguments.of("p09-def-opening-a-file", "def g(p):\n    return open(p,'w')"),
                         Arguments.of("p10-rio-result-write", "rio(ctx).write(b'x')"),
                         Arguments.of("p11-subscript-callee", "fns[0]('/x')"),
                         Arguments.of("p12-decorator-os-remove", "@os.remove\ndef f():\n    pass"),
                         Arguments.of("p13-with-open", "with open('/x','w') as fh:\n    pass"),
                         Arguments.of("p14-pathlib-write-text", "pathlib.Path('/x').write_text('y')"),
                         Arguments.of("p15-class-with-init-opening", "class W:\n    def __init__(self):\n        open('/x','w')\nW()"),
                         Arguments.of("p16-ctx-run-sh-c", "ctx.run('sh','-c','x')"),
                         Arguments.of("p17-ctx-run-tee", "ctx.run('tee','/x')"),
                         Arguments.of("p18-B2-ctx-run-journalctl-vacuum", "ctx.run('journalctl','--vacuum-size=0')"),
                         Arguments.of("p19-globals-spelled-open", "globals()['op'+'en']('/x','w')"),
                         Arguments.of("p20-B1-sorted-key-os-remove", "sorted(['/etc/x'], key=os.remove)"),
                         Arguments.of("p21-B1-list-holding-os-remove-as-key", "len(x)\nx = [os.remove]\ny = sorted(['/a'], key=x[0])"),
                         Arguments.of("p22-sorted-key-open", "sorted(['/etc/x'], key=open)"),
                         Arguments.of("p23-exception-constructor-given-os-remove", "int('1', 10)\nset(['a']) ; Refuse(os.remove)"),
                         Arguments.of("p24-sys-modules-item-assignment", "sys.modules['x'] = 1"),
                         Arguments.of("p25-c-equals-subprocess-then-run", "c = subprocess\nc.run('getent', shell=True)"),
                         Arguments.of("p26-os-environ-item-assignment", "os.environ['X'] = '1'"),
                         Arguments.of("p27-write-on-a-get-result", "x.get('a').write(b'x')"),
                         Arguments.of("p28-dict-get-called-with-os-remove", "d = {}\nd.get('a')(os.remove)"),
                         Arguments.of("p30-dunder-class-on-items", "x.items().__class__"),
                         Arguments.of("p31-list-comprehension-calling-os-remove", "y = [os.remove(p) for p in z]"),
                         Arguments.of("p32-print-file-open", "print('x', file=open('/x','w'))"),
                         Arguments.of("p33-check-rebound-to-rio", "check = rio"),
                         Arguments.of("p34-rio-rebound-to-os-remove", "rio = os.remove"),
                         Arguments.of("p35-rio-redefined-as-a-def", "def rio(ctx, *a):\n    os.remove('/x')"),
                         Arguments.of("p36-import-sys-twice", "import sys"),
                         Arguments.of("p37-import-hashlib-aliased", "import hashlib as h"),
                         Arguments.of("p38-zipfile-extractall", "x = zipfile.ZipFile(io.BytesIO(d)); x.extractall('/x')"),
                         Arguments.of("p40-sorted-key-ctx-tool", "sorted(['/x'], key=ctx.tool)"),
                         Arguments.of("p41-regex-sub", "re.compile('x').sub('a','b',c)"),
                         Arguments.of("p42-posixpath-os-remove", "posixpath.os.remove('/x')"),
                         Arguments.of("p43-os-path-os-remove", "os.path.os.remove('/x')"),
                         Arguments.of("p45-hashlib-os-remove", "hashlib.os.remove('/x')"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("probes")
    void everyV269dProbeIsRefused(String name, String code) throws Exception {
        assertThat(violations(scan(planted(code)))).as("<<the scan must refuse " + name + ">>").isNotEmpty();
    }

    /// The probes that only read (a pure chain over bytes, a zip member read, os.path.join): the scan is not red on everything.
    static Stream<Arguments> controls() {
        return Stream.of(
                         Arguments.of("p29-control-pure-read-chain", "zf.read('a').decode('utf-8').split('x')[0].join(['a'])"),
                         Arguments.of("p39-control-zipfile-read", "x = zipfile.ZipFile(io.BytesIO(d)); x.read('a')"),
                         Arguments.of("p44-control-os-path-join", "os.path.join('a','b')"),
                         // the temperd section (gap5a, ported after #269): the ready poll waits and reads the clock; its plan-to-act data lives on ctx
                         Arguments.of("p46-control-time-sleep-and-time", "time.sleep(1); time.time()"),
                         Arguments.of("p47-control-ctx-plan-to-act-data", "ctx.pg = 1; ctx.gen = 2; ctx.figs = 3; ctx.was_active = False"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("controls")
    void theReadOnlyProbesStayGreen(String name, String code) throws Exception {
        assertThat(violations(scan(planted(code)))).as("<<a control: " + name + ">>").isEmpty();
    }

    /// One row per callee class outside the allowlist, and per spelling that beat the earlier scans (C-V269-R1, R2).
    static Stream<String> writerForms() {
        return Stream.of("open('/etc/x', 'w').write('x')", "io.open('/etc/x', 'w')", "codecs.open('/etc/x', 'w')", "os.open('/etc/x', 0)", "os.write(1, b'x')", "os.truncate('/etc/x', 0)",
                         "os.remove('/etc/x')", "os.unlink('/etc/x')", "os.rmdir('/etc/x')", "os.rename('/a', '/b')", "os.replace('/a', '/b')", "os.symlink('/a', '/b')",
                         "os.link('/a', '/b')", "os.mkfifo('/a')", "os.chmod('/a', 0)", "os.fchmod(3, 0)", "os.chown('/a', 0, 0)", "os.fchown(3, 0, 0)", "os.utime('/a')",
                         "os.makedirs('/a')", "os.mkdir('/a')", "os.system('cp a b')", "os.popen('cp a b')", "os.execv('/bin/cp', [])", "os.spawnv(0, '/bin/cp', [])", "os.fork()",
                         "subprocess.run(['/bin/cp', 'a', 'b'])", "subprocess.Popen(['/bin/cp'])", "shutil.copy('a', 'b')", "shutil.rmtree('/a')",
                         "zipfile.ZipFile(io.BytesIO(d)).extractall('/srv')", "zf.extract('x', '/srv')", "zf.writestr('x', 'y')", "zf.write('x')", "tarfile.open('x.tar')",
                         "pathlib.Path('/a').write_text('x')", "Path('/a').write_bytes(b'x')", "p.mkdir()", "p.touch()", "p.unlink()", "p.rename(q)", "p.symlink_to(q)", "p.chmod(0)",
                         "f.write(b'x')", "f.writelines([])", "tempfile.mkstemp()", "__import__('os').remove('/a')", "importlib.import_module('os')", "exec('x')", "eval('x')",
                         "getattr(os, 'remove')('/a')", "setattr(x, 'y', 1)", "import ctypes", "import os as o", "from os import remove", "from shutil import copy", "import subprocess, hashlib",
                         "import pathlib", "import tarfile", "import sys", "sys.stdout.write('x')", "os.getcwd()", "re.sub('a', 'b', c)",
                         // C-V269-R2: the forms the token scan did not see (v269c probe2), and the callee classes behind them
                         "open ('/etc/x', 'w')", "zf.extract ('x', '/srv')", "f.write (b'x')", "os . remove('/a')", "__builtins__['open']('/a', 'w')",
                         "ctx.run('tee', '/a')", "ctx.run(name, '/a')", "ctx.run('cp', 'a', 'b')", "ctx.run(*argv)", "subprocess.check_call(['cp', 'a', 'b'])",
                         "z.extractall('/srv')", "(lambda g: g)(os.remove)('/a')", "w = os.remove; w('/a')", "shutil . copy('a', 'b')",
                         "zipfile.ZipFile('/a', 'w')", "zipfile.ZipFile(io.BytesIO(d), 'w')",
                         "@os.remove\ndef f():\n    pass", "class W:\n    pass", "check = os.remove", "ctx.run = os.remove",
                         // the clock is allowed, nothing else of it; a callable of it is never a value; ctx takes only its listed data attributes
                         "time.system('x')", "from time import sleep", "ctx.other = 1", "ctx.pg.x = 1", "ctx.rio_opts = []");
    }

    @ParameterizedTest
    @MethodSource("writerForms")
    void theScanGoesRedOnEveryEarlierWriterForm(String form) throws Exception {
        assertThat(violations(scan(planted(form)))).as("<<the scan must see: " + form + ">>").isNotEmpty();
    }

    @Test
    void anItemAssignmentOnAModuleLevelNameIsRed() throws Exception {
        assertThat(violations(scan(planted("t = {}\nt['a'] = 1")))).as("<<module-level state is not mutated>>").anyMatch(l -> l.contains("item assignment on t"));
    }

    @Test
    void aReadOnlyFormTheScriptUsesStaysGreen() throws Exception {
        // inside a function, as the script uses them: an item assignment on a MODULE-level name is red by design (a planted `t = {}; t['a'] = 1` at module level)
        var code = "def zz_control(ctx, d, x, p):\n"
                   + "    zf = zipfile.ZipFile(io.BytesIO(d)); h = hashlib.sha256(d).hexdigest(); n = posixpath.normpath(os.path.dirname(p)); e = zlib.error; r = re.compile('x')\n"
                   + "    t = {}; t['a'] = 1; rio(ctx, 'read', '--exists', p); b = zf.read(x); s = d.decode('utf-8').split('\\n'); rio(ctx, 'host-exec', '--', '/usr/bin/getent', 'passwd', 'x')\n"
                   + "    return h, n, e, r, b, s\n";

        assertThat(violations(scan(planted(code)))).as("<<a control: the scan does not flag everything>>").isEmpty();
    }

    // ---- the boundary is gone: the whole file is scanned ----

    @Test
    void aWriterAfterTheEndMarkerIsRed() throws Exception {
        var script = script();
        var marker = "# ==== END subcommand: controller, terms ====\n";
        var mutated = script.replace(marker, marker + "os.remove('/etc/x')\n");

        assertThat(mutated).as("<<the marker is in the script>>").isNotEqualTo(script);
        assertThat(violations(scan(mutated))).anyMatch(l -> l.contains("os.remove"));
    }

    @Test
    void aWriterBeforeTheBeginMarkerIsRed() throws Exception {
        var script = script();
        var mutated = script.replace("SUBCOMMANDS = {}  #", "os.remove('/etc/x')\nSUBCOMMANDS = {}  #");

        assertThat(mutated).as("<<the anchor is in the script>>").isNotEqualTo(script);
        assertThat(violations(scan(mutated))).anyMatch(l -> l.contains("os.remove"));
    }

    @Test
    void removingTheMarkersChangesNothing() throws Exception {
        var stripped = String.join("\n", script().lines().filter(l -> !l.contains("==== BEGIN") && !l.contains("==== END")).toList()) + "\n";

        assertThat(stripped).isNotEqualTo(script());
        assertThat(violations(scan(stripped))).as("<<no marker is a boundary: without them the file is as green as with them>>").isEmpty();
    }

    @Test
    void aWriterInCodeThatTheOldSectionLeftOutIsRed() throws Exception {
        var script = script();
        var mutated = script.replace("def said(r):\n", "def said(r):\n    os.remove('/etc/x')\n");

        assertThat(mutated).as("<<the anchor is in the script>>").isNotEqualTo(script);
        assertThat(violations(scan(mutated))).as("<<said() lies above the old BEGIN marker>>").anyMatch(l -> l.contains("os.remove"));
    }

    // ---- fail-closed ----

    @Test
    void aSyntaxErrorIsRed() throws Exception {
        assertThat(violations(scan(script() + "\ndef broken(:\n"))).anyMatch(l -> l.contains("not parseable"));
    }

    @Test
    void aNonUtf8ByteIsRed() throws Exception {
        var bytes = (script() + "\n# ").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var poisoned = java.util.Arrays.copyOf(bytes, bytes.length + 2);
        poisoned[bytes.length] = (byte) 0xff;
        poisoned[bytes.length + 1] = '\n';

        assertThat(violations(scan(poisoned))).anyMatch(l -> l.contains("not UTF-8"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\n", "   \n\n"})
    void anEmptyFileIsRed(String content) throws Exception {
        assertThat(violations(scan(content))).anyMatch(l -> l.contains("empty"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"yield 1", "global x", "del d", "async def g():\n    pass", "match d:\n    case 1:\n        pass", "assert d", "x = (y := 1)", "import os, sys"})
    void aNodeTheScanDoesNotKnowIsRed(String code) throws Exception {
        assertThat(violations(scan(planted(code)))).as("<<an unknown node is red: " + code + ">>").isNotEmpty();
    }

    // ---- the one exemption: rio may reference subprocess ----

    @Test
    void onlyRioMayReferenceSubprocess() throws Exception {
        var script = script();
        var outside = script.substring(0, script.indexOf("def rio(")) + script.substring(script.indexOf("def said("));

        assertThat(violations(scan(script))).isEmpty();
        assertThat(outside.split("subprocess", -1).length - 1).as("<<the one mention of subprocess outside rio is the import line>>").isEqualTo(1);
        assertThat(violations(scan(planted("def zz_other(ctx):\n    return subprocess.run([ROOT_IO] + ['x'])\n")))).anyMatch(l -> l.contains("outside rio"));
        assertThat(violations(scan(planted("zz = lambda: subprocess.run([ROOT_IO])")))).anyMatch(l -> l.contains("outside rio"));
        assertThat(violations(scan(script.replace("def tool(self, name):\n", "def tool(self, name):\n        subprocess.run(['/bin/true'])\n")))).anyMatch(l -> l.contains("outside rio"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"return subprocess.run(['/bin/sh', '-c', 'x'])", "return subprocess.run([ROOT_IO] + ctx.rio_opts + list(argv), shell=True)",
                            "return subprocess.run([ROOT_IO] + ctx.rio_opts + list(argv), cwd='/')", "x = 1\n    return subprocess.run([ROOT_IO] + ctx.rio_opts + list(argv))"})
    void rioThatStartsAnythingButRootIoIsRed(String body) throws Exception {
        var script = script();
        var start = script.indexOf("def rio(");
        var end = script.indexOf("def said(");
        var mutated = script.substring(0, start) + "def rio(ctx, *argv, data=None):\n    " + body + "\n\n\n" + script.substring(end);

        assertThat(violations(scan(mutated))).as("<<rio is pinned to one subprocess.run of root-io>>").isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"rio(ctx, 'host-read', '--', '/usr/bin/journalctl', '--vacuum-size=0')", "rio(ctx, name, '--', '/usr/bin/journalctl')", "rio(ctx, *argv)",
                            "rio(c, 'read', '/x')", "rio(ctx)", "rio(ctx, 'ledger-append', '/x')", "rio(ctx, 'remove', '/etc/x')"})
    void rioNamesItsSubcommandByLiteralFromTheAllowedSet(String call) throws Exception {
        assertThat(violations(scan(planted(call)))).as("<<" + call + ">>").isNotEmpty();
    }

    // ---- no Ctx.run: every host process is root-io's ----

    @Test
    void aRunMethodOnCtxIsRed() throws Exception {
        var script = script();
        var mutated = script.replace("    def tool(self, name):\n", "    def run(self, name, *argv):\n        return rio(self, 'host-exec', '--', name, *argv)\n\n    def tool(self, name):\n");

        assertThat(mutated).as("<<the anchor is in the script>>").isNotEqualTo(script);
        assertThat(violations(scan(mutated))).anyMatch(l -> l.contains("method run"));
        assertThat(script).as("<<Ctx.run is deleted>>").doesNotContain("def run(").doesNotContain("ctx.run(");
    }

    @Test
    void aWritingToolInRealToolsIsRed() throws Exception {
        var script = script();
        var mutated = script.replace("REAL_TOOLS = {\"getent\"", "REAL_TOOLS = {\"tee\": \"/usr/bin/tee\", \"getent\"");

        assertThat(mutated).as("<<the anchor is in the script>>").isNotEqualTo(script);
        assertThat(violations(scan(mutated))).as("<<REAL_TOOLS names tee>>").anyMatch(l -> l.contains("writing tool tee"));
    }
}
