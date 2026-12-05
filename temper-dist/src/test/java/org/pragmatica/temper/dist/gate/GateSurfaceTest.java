package org.pragmatica.temper.dist.gate;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// The installed file's surface (design 13.4.4: the shebang, "the installed gate takes no file argument", standard library
/// only, the act form of B2). These run the file itself with no seam: every case is refused before any input is read,
/// so they hold on a host whether or not `/etc/temper` exists.
class GateSurfaceTest {
    @Test
    void theShebangIsOneToken_exactlyAsTheDesignSaysIt() throws Exception {
        var first = Files.readAllLines(GateFixture.GATE).getFirst();

        assertThat(first).isEqualTo("#!/usr/bin/python3 -IS");
        assertThat(Files.isExecutable(GateFixture.GATE)).isTrue();
    }

    @Test
    void onlyTheStandardLibraryIsImported() throws Exception {
        var imports = Files.readAllLines(GateFixture.GATE)
                           .stream()
                           .filter(l -> l.matches("^(import|from) .*"))
                           .collect(Collectors.toList());

        assertThat(imports).containsExactlyInAnyOrder("import errno",
                                                      "import hashlib",
                                                      "import os",
                                                      "import re",
                                                      "import resource",
                                                      "import stat",
                                                      "import subprocess",
                                                      "import sys");
    }

    @ParameterizedTest
    @ValueSource(strings = {"--check reboot --rows f", "--check reboot f", "--rows f --check reboot", "--check", "--check reboot --all-workers", "--check reboot --worker-term", "--check reboot --worker-term x", "--rows /tmp/x --standing /tmp/y --hosts-map /tmp/z --md5 a,b,c", ""})
    void anyOtherArgument_isAUsageRefusal_andNoInputIsOpened(String line) throws Exception {
        var args = line.isEmpty()
                   ? new String[0]
                   : line.split(" ");
        var result = GateFixture.runInstalled(args);

        assertThat(result.rc()).as(line).isEqualTo(64);
        assertThat(result.err()).startsWith("temper-gate: refuse 64 usage");
        assertThat(result.out()).isEmpty();
    }

    /// B1+B2 merge invariant (one reader, one grammar): the id and decimal grammars are each written once, and every regex site of
    /// the file is in this list with the grammar piece it stands on. A new site is a decision: it joins the list only with the
    /// piece (ID, DECIMAL, a hex or time form) it is built from, so a second id or number regex cannot enter unseen.
    @Test
    void everyRegexSiteIsListed_andTheIdAndDecimalGrammarsAreWrittenOnce() throws Exception {
        var sites = new ArrayList<String>();
        var function = "";
        var source = Files.readAllLines(GateFixture.GATE).stream().filter(l -> !l.stripLeading().startsWith("#")).toList();

        for (var line : source) {
            if (line.stripLeading().startsWith("def ")) function = line.strip().substring(4, line.strip().indexOf('('));
            var m = java.util.regex.Pattern.compile("^(\\w+) = re\\.compile\\(|re\\.(match|fullmatch|search|sub|findall|split|compile)\\(").matcher(line.strip());
            if (m.find()) sites.add(m.group(1) != null ? m.group(1) : function + ":" + m.group(2));
        }

        assertThat(sites).containsExactly("SCOPE_ID", "USER_SERVICE", "ID", "DECIMAL", "ROW_LINE", "PATH_TOKEN", "LEDGER_LINE", "HOLE", "BOUND",
                                          "FRAGMENT_TARGET", "NO_IDENTITY", "UNIT_TOKEN", "LIMIT_LINE", "NOT_PRINTABLE", "HOSTS_LINE",
                                          "parse_standing:fullmatch", "_uid_min:fullmatch", "_user_slice_uids:match", "hole_fits:fullmatch");
        var text = String.join("\n", source);

        assertThat(text.split(java.util.regex.Pattern.quote("[A-Za-z0-9][A-Za-z0-9._-]*"), -1)).as("the id grammar").hasSize(2);
        assertThat(text.split(java.util.regex.Pattern.quote("[1-9][0-9]*"), -1)).as("the decimal grammar").hasSize(2);
    }

    /// B2: the file holds exactly two process sites, the reader's `subprocess.run` (a read-only `systemctl show`, in
    /// `_read_command`) and the act form's one `os.execve` (step 7, in `exec_replace`). Any third site, or either site in
    /// another function, fails here; `--check` reaches no execve (GateActTest pins that on the running file).
    @Test
    void theFileHoldsExactlyTwoProcessSites_theReadersRunAndTheActFormsOneExecve() throws Exception {
        var sites = new ArrayList<String>();
        var function = "";

        for (var line : Files.readString(GateFixture.GATE).split("\n")) {
            if (line.startsWith("def ")) function = line.substring(4, line.indexOf('('));
            if (line.matches(".*(subprocess\\.(run|Popen|call|check_call|check_output)\\(|os\\.(exec|system|popen|spawn|posix_spawn)).*")) {
                sites.add(function + ": " + line.strip());
            }
        }

        assertThat(sites).hasSize(2);
        assertThat(sites.get(0)).startsWith("_read_command: ").contains("subprocess.run(argv");
        assertThat(sites.get(1)).startsWith("exec_replace: ").contains("os.execve(path, argv, environment)");
    }

    /// C-GATE-PARSE's enforcer: no byte of a caller-supplied path reaches an open() the gate performs. The gate has exactly these
    /// open sites, each reached with a path built from the environment's fixed root, a fixed name or a kernel-listed pid or cgroup
    /// directory; a new site (or a changed argument) fails here and needs a new ruling, not a new line in this list.
    @Test
    void theGateOpensOnlyItsFixedPaths_noOpenSiteTakesACallerPath() throws Exception {
        var lines = List.of(Files.readString(GateFixture.GATE).split("\n"));
        var opens = lines.stream()
                         .filter(l -> l.matches(".*((?<![\\w.])open\\(|\\bio\\.|pathlib|\\bPath\\(|read_text|read_bytes|\\bos\\.(open|fdopen|scandir|listdir|walk|popen)\\().*"))
                         .map(String::strip)
                         .collect(Collectors.toList());
        var reads = lines.stream()
                         .filter(l -> l.contains("host_read(") && !l.contains("def host_read("))
                         .map(String::strip)
                         .collect(Collectors.toList());

        assertThat(opens).containsExactly("fd = os.open(where, flags)",
                                          "with os.fdopen(fd, \"rb\", closefd=False) as handle:",
                                          "with os.scandir(where) as entries:");
        assertThat(reads).containsExactly("state, data = host_read(INPUT, env.path(INPUT_DIR + \"/\" + name), env.owner)",
                                          "state, entries = host_read(LISTING, base)",
                                          "state, sub = host_read(LISTING, below)",
                                          "state, data = host_read(FILE, where)",
                                          "status = host_read(FILE, self.env.path(\"/proc/%d/status\" % pid))",
                                          "stat_line = host_read(FILE, self.env.path(\"/proc/%d/stat\" % pid))",
                                          "state, data = host_read(FILE, self.env.path(\"/etc/login.defs\"))",
                                          "state, out = host_read(COMMAND, (\"systemctl show %s\" % unit, command))",
                                          "state, out = host_read(COMMAND, (\"systemctl show %s\" % unit, command))",
                                          "state, data = host_read(FILE, env.path(\"/etc/passwd\"))",
                                          "state, data = host_read(FILE, env.path(\"%s/%s/memory.max\" % (CGROUP_ROOT, m.group(1))))",
                                          "state, data = host_read(FILE, env.path(\"/proc/1/limits\"))");
        assertThat(lines).as("--parse is given its input as bytes, never a path").contains("def parse_form(kind, stdin):");
    }
}
