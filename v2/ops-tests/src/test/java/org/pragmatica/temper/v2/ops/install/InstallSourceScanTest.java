package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// Every root write of `temper-install controller|terms` goes through root-io (plan section 3, brief: never a second writer). A source scan, because a second writer
/// is a way the behaviour tests cannot see until it is used. C-V269-R2: two rounds of a token denylist were beaten (`open (`, `os . remove(`, `__builtins__['open'](`,
/// `ctx.run('tee', ..)`), so the mechanism is an allowlist, not a list of spelled forms: `install-scan/scan_section.py` parses the section with `python3 -I -B` and the
/// stdlib `ast`, and every Call node must name a callee on its allowlist (root-io entry points, `ctx.run` with a string-literal read-only tool, pure helpers; each entry
/// carries its reason). Every other callee is red, however it is spelled. `REAL_TOOLS` holds no writing tool.
class InstallSourceScanTest {
    static final Path SCANNER = Path.of("src", "test", "resources", "install-scan", "scan_section.py").toAbsolutePath();

    @TempDir
    Path tmp;

    /// What the scanner prints for `content` in `mode` ("section": a whole temper-install; "snippet": code parsed as the section): violation lines, then `calls=<n>`.
    List<String> scan(String mode, String content) throws Exception {
        var file = Files.writeString(tmp.resolve("scanned-" + System.nanoTime() + ".py"), content);
        var process = new ProcessBuilder("python3", "-I", "-B", SCANNER.toString(), mode, file.toString()).redirectErrorStream(true).start();
        var out = new String(process.getInputStream().readAllBytes());

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).as("<<the scanner finished>>").isTrue();
        assertThat(process.exitValue()).as("<<the scanner ran>> " + out).isZero();
        return out.lines().toList();
    }

    static long calls(List<String> lines) {
        return Long.parseLong(lines.getLast().substring("calls=".length()));
    }

    static List<String> violations(List<String> lines) {
        return lines.subList(0, lines.size() - 1);
    }

    @Test
    void theControllerAndTermsSectionCallsNothingOutsideTheAllowlist() throws Exception {
        var lines = scan("section", Files.readString(InstallFixture.SCRIPT));

        assertThat(violations(lines)).as("<<a callee outside the allowlist, or a writing tool in REAL_TOOLS>>").isEmpty();
        assertThat(calls(lines)).as("<<the scan really read the section: it is not parsing an empty file>>").isGreaterThan(100);
    }

    /// One row per callee class outside the allowlist, and per spelling that beat the token scan. The scan must go red on each.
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
                         "def open(x):\n    return x\nopen('/a')", "REAL_TOOLS['tee'] = '/usr/bin/tee'", "zipfile.ZipFile('/a', 'w')", "zipfile.ZipFile(io.BytesIO(d), 'w')",
                         "@os.remove\ndef f():\n    pass", "class W:\n    pass", "check = os.remove", "ctx.run = os.remove");
    }

    @ParameterizedTest
    @MethodSource("writerForms")
    void theScanGoesRedOnEveryCalleeOutsideTheAllowlist(String form) throws Exception {
        assertThat(violations(scan("snippet", form + "\n"))).as("<<the scan must see: " + form + ">>").isNotEmpty();
    }

    @Test
    void theScanStaysGreenOnTheReadOnlyFormsTheSectionUses() throws Exception {
        var code = "import hashlib\nimport io\nimport posixpath\nimport zipfile\nimport zlib\n"
                   + "zf = zipfile.ZipFile(io.BytesIO(d)); h = hashlib.sha256(d).hexdigest(); n = posixpath.normpath(os.path.dirname(p)); e = zlib.error; r = re.compile('x')\n"
                   + "d = {}; d['a'] = 1; ctx.run('getent', 'passwd'); rio(ctx, 'read', '--exists', p); b = zf.read(i); x = out.decode('utf-8').split('\\n')\n";

        assertThat(violations(scan("snippet", code))).as("<<a control: the scan does not flag everything>>").isEmpty();
    }

    @Test
    void aCallToAnythingInsertedIntoTheRealSectionIsRedAtItsLine() throws Exception {
        var script = Files.readString(InstallFixture.SCRIPT);
        var anchor = "def zip_arg(value):\n";
        var mutated = script.replace(anchor, anchor + "    os.remove('/etc/x')\n");

        assertThat(mutated).as("<<the anchor is in the script>>").isNotEqualTo(script);
        assertThat(violations(scan("section", mutated))).as("<<the section mode sees a writer>>").anyMatch(l -> l.contains("os.remove"));
    }

    @Test
    void aWritingToolInRealToolsIsRed() throws Exception {
        var script = Files.readString(InstallFixture.SCRIPT);
        var mutated = script.replace("REAL_TOOLS = {\"getent\"", "REAL_TOOLS = {\"tee\": \"/usr/bin/tee\", \"getent\"");

        assertThat(mutated).as("<<the anchor is in the script>>").isNotEqualTo(script);
        assertThat(violations(scan("section", mutated))).as("<<REAL_TOOLS names tee>>").anyMatch(l -> l.contains("writing tool tee"));
    }
}
