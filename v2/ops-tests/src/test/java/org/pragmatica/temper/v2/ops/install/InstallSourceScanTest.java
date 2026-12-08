package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// Every root write of `temper-install controller|terms` goes through root-io (plan section 3, brief: never a second writer). A source scan, because a second writer
/// is a way the behaviour tests cannot see until it is used (C-V269-R1 F5: the first scan caught `open(` and nothing else). Three layers, each with one test row per
/// writer form it must catch:
///  - a denylist of writer tokens (`FORBIDDEN`: file writes, renames, links, permission changes, subprocesses, archive extraction, pathlib writers, dynamic code);
///  - an import allow-list: the section imports only the five read-only modules, so an alias (`import os as o`, `from os import remove`) is red;
///  - an attribute allow-list for the modules the section uses (`os.` only `path`, `zipfile.` only the readers, ...), so a writer nobody listed is red too.
class InstallSourceScanTest {
    static final List<String> FORBIDDEN = List.of("open(", "os.remove", "os.unlink", "os.rename", "os.replace", "os.symlink", "os.link", "os.chmod", "os.chown", "os.makedirs", "os.mkdir",
                                                  "os.rmdir", "shutil", "write_text", "write_bytes", "tempfile", "os.system", "import ctypes", "subprocess", "extractall", "extract(",
                                                  "os.write", "os.truncate", "os.ftruncate", "os.fchmod", "os.fchown", "os.lchown", "os.utime", "os.mkfifo", "os.mknod", "os.sendfile",
                                                  "os.copy_file_range", "os.popen", "os.exec", "os.spawn", "os.posix_spawn", "os.fork", "tarfile", "pathlib", "Path(", ".mkdir(", ".touch(",
                                                  ".unlink(", ".rmdir(", ".rename(", ".symlink_to(", ".chmod(", ".write(", ".writestr(", ".writelines(", "__import__", "importlib", "exec(",
                                                  "eval(", "getattr(", "setattr(", "globals(");
    static final Set<String> IMPORTS = Set.of("hashlib", "io", "posixpath", "zipfile", "zlib");
    static final Map<String, Set<String>> ATTRIBUTES = Map.of("os", Set.of("path"), "zipfile", Set.of("ZipFile", "BadZipFile"), "io", Set.of("BytesIO"), "hashlib", Set.of("sha256"),
                                                              "posixpath", Set.of("normpath", "dirname", "basename"), "zlib", Set.of("error"), "re", Set.of("compile"),
                                                              "argparse", Set.of("ArgumentTypeError"), "sys", Set.of());
    static final Pattern IMPORT = Pattern.compile("^\\s*(?:import\\s+([\\w., ]+)|from\\s+([\\w.]+)\\s+import\\b)", Pattern.MULTILINE);
    static final Pattern ATTRIBUTE = Pattern.compile("\\b(os|zipfile|io|hashlib|posixpath|zlib|re|argparse|sys)\\.(\\w+)");

    /// What the layers find in `code` (comments already removed): the empty list for a section that writes through root-io only.
    static List<String> violations(String code) {
        var found = new ArrayList<String>();

        FORBIDDEN.stream().filter(code::contains).forEach(t -> found.add("token " + t));

        var imports = IMPORT.matcher(code);

        while (imports.find()) {
            var modules = imports.group(2) != null ? List.of(imports.group(2)) : List.of(imports.group(1).split("\\s*,\\s*"));

            for (var m : modules) {
                if (!IMPORTS.contains(m.trim())) {
                    found.add("import " + m.trim());
                }
            }
        }

        var attributes = ATTRIBUTE.matcher(code);

        while (attributes.find()) {
            if (!ATTRIBUTES.get(attributes.group(1)).contains(attributes.group(2))) {
                found.add("attribute " + attributes.group());
            }
        }
        return found;
    }

    static String stripComments(String section) {
        return String.join("\n", section.lines().map(l -> l.replaceFirst("#.*$", "")).toList());
    }

    @Test
    void theControllerAndTermsSectionNamesNoWriterOtherThanRootIo() throws Exception {
        var whole = Files.readString(InstallFixture.SCRIPT);
        var begin = whole.indexOf("==== BEGIN subcommand: controller, terms");
        var end = whole.indexOf("==== END subcommand: controller, terms");

        assertThat(begin).as("<<the marker lines of this lane are in the file>>").isNotNegative();
        assertThat(end).isGreaterThan(begin);

        var code = stripComments(whole.substring(begin, end));

        assertThat(violations(code)).as("<<a root write outside root-io>>").isEmpty();
        assertThat(code).as("<<the section really goes through root-io: this scan is not reading an empty file>>").contains("install-archive", "symlink", "install-from-commit");
    }

    /// One row per writer form: a line a second writer would add to the section. The scan must go red on each.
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
                         "import pathlib", "import tarfile", "import sys", "sys.stdout.write('x')", "os.getcwd()", "os.environ", "re.sub('a', 'b', c)",
                         // C-V269-R2: the forms the token scan did not see (v269c probe2), and the callee classes behind them
                         "open ('/etc/x', 'w')", "zf.extract ('x', '/srv')", "f.write (b'x')", "os . remove('/a')", "__builtins__['open']('/a', 'w')",
                         "ctx.run('tee', '/a')", "ctx.run(name, '/a')", "ctx.run('cp', 'a', 'b')", "ctx.run(*argv)", "subprocess.check_call(['cp', 'a', 'b'])",
                         "z.extractall('/srv')", "(lambda g: g)(os.remove)('/a')", "w = os.remove; w('/a')", "shutil . copy('a', 'b')");
    }

    @ParameterizedTest
    @MethodSource("writerForms")
    void theScanGoesRedOnEveryWriterForm(String form) {
        assertThat(violations("def f(ctx):\n    " + form + "\n")).as("<<the scan must see: " + form + ">>").isNotEmpty();
    }

    @Test
    void theScanStaysGreenOnTheReadOnlyFormsTheSectionUses() {
        var code = "import hashlib\nimport io\nimport posixpath\nimport zipfile\nimport zlib\n"
                   + "zf = zipfile.ZipFile(io.BytesIO(d)); h = hashlib.sha256(d).hexdigest(); n = posixpath.normpath(os.path.dirname(p)); e = zlib.error; r = re.compile('x')\n";

        assertThat(violations(code)).as("<<a control: the scan does not flag everything>>").isEmpty();
    }
}
