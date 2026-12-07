package org.pragmatica.temper.v2.ops.rootio;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// The mutants of the gate (C-ROOT-IO condition 4): each check of [RootIoGate] is switched off alone (its pattern is not evaluated),
/// and the one fixture that exists for it must stop being reported. A check no fixture depends on is decoration, and a check with no
/// fixture here fails [#everyCheckHasAFixture]. [RootIoGateTest] is the other half: the fixture is red with every check on.
class RootIoGateMutationTest {
    private record Row(String form, boolean python, String kind, boolean pipefail) {}

    private static final Map<String, Row> ROWS = new LinkedHashMap<>();

    static {
        bash("redirect-out", "echo x > /etc/f", "redirect to a file");
        bash("redirect-in", "while read -r l; do :; done < /etc/f", "input redirect from a file");
        bash("writer-command", "cp a b", "direct write command cp");
        bash("sed-i", "sed -i s/a/b/ /x", "direct write command sed -i");
        bash("reader-first", "cat /etc/f", "direct read command cat");
        bash("reader-always", "ls /etc", "direct read command ls");
        bash("host-reader", "getent passwd root", "host read outside host-read: getent");
        bash("file-test", "[ -e /x ]", "file test");
        ROWS.put("devnull-pipe", new Row("foo 2>/dev/null | head -1", false, "2>/dev/null | without pipefail", false));
        bash("set-dashdash", "set -- $(a b)", "set -- $(...)");
        bash("or-true", "\"$ROOT_IO\" write f || true", "rc dropped by || true");
        bash("rc-unread", "x=$(\"$ROOT_IO\" read f) || rc=$?", "rc captured but never read");
        bash("local-assign", "local x=$(\"$ROOT_IO\" read f)", "rc masked by local x=$(...)");
        bash("subst-assign", "x=$(\"$ROOT_IO\" read f)", "root-io rc not captured in $(...)");
        bash("bare-root-io", "root-io read /etc/x", "root-io found by PATH");
        bash("root-io-assign", "ROOT_IO=/usr/local/lib/root-io", "ROOT_IO not derived from the script's own location");
        python("py-open", "open(p)", "direct file operation");
        python("py-os", "os.makedirs(p)", "direct file operation");
        python("py-probe", "os.path.exists(p)", "direct file operation");
        python("py-modules", "import shutil", "direct file operation");
        python("py-subprocess", "subprocess.run([\"cp\", a, b])", "subprocess of a writer or host reader");
        python("py-shell", "subprocess.run(cmd, shell=True)", "subprocess of a writer or host reader");
        python("py-root-io-assign", "ROOT_IO = '/x/root-io'", "ROOT_IO not derived from the script's own location");
    }

    private static void bash(String id, String form, String kind) {
        ROWS.put(id, new Row(form, false, kind, true));
    }

    private static void python(String id, String form, String kind) {
        ROWS.put(id, new Row(form, true, kind, true));
    }

    private static List<String> scan(Row row) {
        var text = row.python()
                   ? "#!/usr/bin/python3\nimport os\n" + row.form() + "\n"
                   : "#!/usr/bin/env bash\n" + (row.pipefail() ? "set -euo pipefail\n" : "set -eu\n") + row.form() + "\n";

        return RootIoGate.sites(text, row.python());
    }

    static List<String> checks() {
        return RootIoGate.IDS;
    }

    @AfterEach
    void restore() {
        RootIoGate.disabled = Set.of();
    }

    @Test
    void everyCheckHasAFixture() {
        assertThat(ROWS.keySet()).containsExactlyInAnyOrderElementsOf(RootIoGate.IDS);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("checks")
    void switchingACheckOff_turnsItsFixtureGreen(String id) {
        var row = ROWS.get(id);

        assertThat(scan(row)).as(id + " with every check on").anyMatch(s -> s.contains(": " + row.kind() + ": "));
        RootIoGate.disabled = Set.of(id);
        assertThat(scan(row)).as(id + " switched off: the fixture is no longer reported as that kind").noneMatch(s -> s.contains(": " + row.kind() + ": "));
    }
}
