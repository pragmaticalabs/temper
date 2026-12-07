package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.gate.GateFixture;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V247-G2 (2): the gate's REAL ledger check (`temper-gate` `read_sources`: the whole ledger through `ledger_form.ledger_last_line`, then the md5 of the
/// installed rows and terms against the last line) accepts what a provisioner run left, and refuses it once a byte of the installed rows differs.
/// The harness is [GateFixture] (the one GateInputsTest drives: gate_harness.py over a fake root, the installed gate and its lib copied from the repo);
/// the three inputs are the provisioner's own bytes, copied from its fake root. The row of the fixture's rows is a `read` row, so `--check` has nothing to
/// refuse past the inputs: the result is the input check's alone.
class ProvisionGateTest {
    @TempDir
    Path work;

    @TempDir
    Path gateDir;

    private GateFixture gateOverTheProvisionersRoot(ProvisionFixture f) throws Exception {
        var gate = new GateFixture(gateDir);

        for (var name : new String[] {"host-gates.rows", "terms", "ledger"}) {
            gate.writeBytes("etc/temper/" + name, Files.readAllBytes(f.root.resolve("etc/temper/" + name)));
        }

        return gate;
    }

    @Test
    void theGateAcceptsTheInstalledRowsTermsAndLedgerOfAProvisionerRun() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("seed.faithful");
        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH gate input run>>").isZero();

        var result = gateOverTheProvisionersRoot(f).run("--check", "c1");

        assertThat(result.rc()).as("<<the gate reads the provisioner's rows, terms and ledger without a Refusal>> %s", result.err()).isZero();
    }

    @Test
    void theGateRefusesTheInstalledRowsChangedByOneByteAfterTheRun() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("seed.faithful");
        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH gate input run>>").isZero();

        var gate = gateOverTheProvisionersRoot(f);
        var rows = Files.readAllBytes(f.root.resolve("etc/temper/host-gates.rows"));

        rows[rows.length - 1] = (byte) (rows[rows.length - 1] == '\n' ? ' ' : '\n');
        gate.writeBytes("etc/temper/host-gates.rows", rows);

        var result = gate.run("--check", "c1");

        assertThat(result.rc()).as("<<one byte of the installed rows differs: 83>> %s", result.err()).isEqualTo(83);
        assertThat(result.err()).as("<<the refusal names the last line>>").contains("host-gates.rows differs from the ledger's last line");
    }
}
