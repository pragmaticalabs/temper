package org.pragmatica.temper.dist.gate;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// Part b of the section 13.4 refactor (the gate's kept set): the ledger grammar is C-LEDGER-FORM's 6-field E3b line, defined once
/// in `ops/v2/gate/lib/ledger_form.py`, and a row with no evaluator refuses 83.
///
/// Mutations: bytecode written by the lib import ([#importingTheLib_writesNoBytecode_underTheInstalledInterpreterFlags]); the ledger read as the 8-field form ([#aSixFieldE3bLedgerLine_isReadByTheGate]); a second definition of the ledger
/// grammar under `ops/v2` ([#ledgerFormPy_isTheOnlyDefinitionOfTheLedgerGrammar]); `condition` raising anything but a
/// Refusal for a row with no evaluator ([#aNonReadRowWithNoEvaluator_is83_asARefusal]).
class GateLedgerFormTest {
    static final Path OPS_V2 = GateFixture.GATE.getParent().getParent();

    @TempDir
    Path dir;

    private String md5(String name) throws Exception {
        var digest = MessageDigest.getInstance("MD5").digest(Files.readAllBytes(dir.resolve("etc/temper/" + name)));

        return "%032x".formatted(new BigInteger(1, digest));
    }

    private void ledger(String content) throws IOException {
        var file = dir.resolve("etc/temper/ledger");

        Files.writeString(file, content);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
    }

    /// The failure input of the kept-set refactor: a non-read row that lists no evaluator. It is `job-clean` in a fixture rows file
    /// (the installed rows do not yet produce it, so there it would be 80). A pin: green before and after.
    @Test
    void aNonReadRowWithNoEvaluator_is83_asARefusal() throws Exception {
        var host = new GateFixture(dir).process(1, 0, 0, "/init.scope", "systemd", 5000)
                                       .write("etc/temper/host-gates.rows",
                                              GateFixture.ROWS + "\nid: job-clean\nkind: capped\nact: gate /usr/bin/true | target: the host\n")
                                       .installed();
        var result = host.run("--check", "job-clean");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).startsWith("temper-gate: refuse 83 row job-clean has no check-form condition");
        assertThat(result.err()).doesNotContain("Traceback").doesNotContain("NameError");
    }

    /// C-LEDGER-FORM's E3b line `<UTC> <act> <md5 rows> <md5 terms> <rev> <sha>` is what the gate's ledger parse reads.
    @Test
    void aSixFieldE3bLedgerLine_isReadByTheGate() throws Exception {
        var host = new GateFixture(dir).process(1, 0, 0, "/init.scope", "systemd", 5000).installed();

        ledger("2026-12-04T00:00:00Z first-act %s %s rev0 %s\n".formatted(md5("host-gates.rows"), md5("terms"), GateFixture.SHA));
        var result = host.run("--check", "drift-read");

        assertThat(result.err()).as("the six-field line is well formed").doesNotContain("ledger has no well-formed last line");
        assertThat(result.rc()).isZero();
    }

    /// The ledger grammar is defined once, in `ops/v2/gate/lib/ledger_form.py`, which the gate imports (and drift-read will): no
    /// other file under `ops/v2` holds the md5 field pattern, the line pattern or the last-line reader.
    @Test
    void ledgerFormPy_isTheOnlyDefinitionOfTheLedgerGrammar() throws Exception {
        var form = OPS_V2.resolve("gate/lib/ledger_form.py");

        assertThat(form).as("the one definition").isRegularFile();
        var markers = List.of("[0-9a-f]{32}", "LEDGER_LINE", "def ledger_last_line");
        var others = new ArrayList<String>();

        try (var files = Files.walk(OPS_V2)) {
            for (var file : files.filter(Files::isRegularFile).filter(f -> !f.equals(form)).collect(Collectors.toList())) {
                var text = Files.readString(file);

                for (var marker : markers) {
                    if (text.contains(marker)) others.add(OPS_V2.relativize(file) + " holds " + marker);
                }
            }
        }
        assertThat(others).as("a second definition of the ledger grammar").isEmpty();
        assertThat(Files.readString(form)).contains(markers);
        assertThat(Files.readString(GateFixture.GATE)).as("the gate imports it").contains("import ledger_form");
    }

    /// The gate writes nothing, and importing `lib/ledger_form.py` must not change that: `-I` leaves the bytecode cache on, so the gate
    /// switches it off before the import. The control imports the same module with the cache left on and must write it.
    @Test
    void importingTheLib_writesNoBytecode_underTheInstalledInterpreterFlags() throws Exception {
        var gate = copyOfTheGateTree("gate-copy");
        var control = copyOfTheGateTree("control-copy");
        var refused = GateFixture.launch(List.of("python3", "-I", "-S", gate.resolve("temper-gate").toString(), "--check", "-x"));
        var imported = GateFixture.launch(List.of("python3", "-I", "-S", "-c",
                                                  "import sys; sys.path.insert(0, sys.argv[1]); import ledger_form",
                                                  control.resolve("lib").toString()));

        assertThat(refused.rc()).as(refused.err()).isEqualTo(83);
        assertThat(imported.rc()).as(imported.err()).isZero();
        assertThat(control.resolve("lib/__pycache__")).as("the control: an import with the cache on writes it").exists();
        assertThat(gate.resolve("lib/__pycache__")).as("the gate's import writes nothing").doesNotExist();
    }

    private Path copyOfTheGateTree(String name) throws IOException {
        var copy = dir.resolve(name);

        Files.createDirectories(copy.resolve("lib"));
        Files.copy(GateFixture.GATE, copy.resolve("temper-gate"));
        Files.copy(OPS_V2.resolve("gate/lib/ledger_form.py"), copy.resolve("lib/ledger_form.py"));

        return copy;
    }
}
