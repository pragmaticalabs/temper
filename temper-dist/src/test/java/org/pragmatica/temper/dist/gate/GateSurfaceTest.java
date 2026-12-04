package org.pragmatica.temper.dist.gate;

import java.nio.file.Files;
import java.util.ArrayList;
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
    @ValueSource(strings = {"--check reboot --rows f", "--check reboot f", "--rows f --check reboot", "--check", "--check reboot --all-workers", "--check reboot --worker-term", "--check -x", "--check reboot --worker-term x", "--rows /tmp/x --standing /tmp/y --hosts-map /tmp/z --md5 a,b,c", ""})
    void anyOtherArgument_isAUsageRefusal_andNoInputIsOpened(String line) throws Exception {
        var args = line.isEmpty()
                   ? new String[0]
                   : line.split(" ");
        var result = GateFixture.runInstalled(args);

        assertThat(result.rc()).as(line).isEqualTo(64);
        assertThat(result.err()).startsWith("temper-gate: refuse 64 usage");
        assertThat(result.out()).isEmpty();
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
}
