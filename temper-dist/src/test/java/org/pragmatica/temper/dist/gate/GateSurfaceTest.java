package org.pragmatica.temper.dist.gate;

import java.nio.file.Files;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// The installed file's surface (design 13.4.4: the shebang, "the installed gate takes no file argument", standard library
/// only, the act form left to G2). These run the file itself with no seam: every case is refused before any input is read,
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

    @Test
    void theActFormIsNotBuiltYet_andRefusesRatherThanExecs() throws Exception {
        var result = GateFixture.runInstalled("reboot", "--", "/usr/bin/systemctl", "reboot");

        assertThat(result.rc()).isEqualTo(64);
        assertThat(result.err()).contains("the act form is not installed in this build");
    }

    @Test
    void theCheckFormsOnlyCommand_isTheReadersReadOnlyCommandRead() throws Exception {
        var calls = List.of(Files.readString(GateFixture.GATE).split("\n"))
                        .stream()
                        .filter(l -> l.matches(".*(subprocess\\.(run|Popen|call|check_call|check_output)\\(|os\\.(exec|system|popen|spawn|posix_spawn)).*"))
                        .collect(Collectors.toList());

        assertThat(calls).hasSize(1);
        assertThat(calls.getFirst()).contains("subprocess.run(argv");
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
                                          "state, out = host_read(COMMAND, (\"systemctl show %s\" % unit, command))");
        assertThat(lines).as("--parse is given its input as bytes, never a path").contains("def parse_form(kind, stdin):");
    }
}
