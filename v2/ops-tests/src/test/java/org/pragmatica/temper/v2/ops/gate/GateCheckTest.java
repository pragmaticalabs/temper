package org.pragmatica.temper.v2.ops.gate;

import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// The check form's condition step (design 13.4.4, step 6) as the registry U1/U2 fill: `CONDITIONS` is `{}` in the installed file,
/// and the test harnesses register the fixture's evaluators (`reboot`, `login-cap-oom`, `c7` and `system-cap-oom` hold; `residue-row`
/// returns one residue line). A read row has nothing to refuse; any other row with no evaluator is 83, never 0 and never a
/// NameError. Inputs, refusals and the command line are [GateInputsTest] and [GateSurfaceTest]. The N(a) arms over a fixture `/proc`
/// went with the gate's Host reader (section 13.4 refactor): the evaluators that read it are U1/U2's.
///
/// Mutations: `--check` exits 0 always ([#anEvaluatorWithResidue_is82_andPrintsTheResidue]); a row with no evaluator passing
/// ([#aNonReadRowWithNoEvaluator_is83_asARefusal]); a dropped id looked up ([#aDroppedRowId_is83_withNoEvaluatorReached]).
class GateCheckTest {
    static final String RESIDUE_ROWS = GateFixture.ROWS + "\nid: residue-row\nkind: reaching\nact: gate /usr/bin/true | target: the host\n";

    @TempDir
    Path dir;

    GateFixture host;

    @BeforeEach
    void quietHost() throws Exception {
        host = new GateFixture(dir);
    }

    @ParameterizedTest
    @ValueSource(strings = {"reboot", "login-cap-oom", "system-cap-oom", "C7"})
    void anEvaluatorThatHolds_exitsZeroAndExecsNothing(String row) throws Exception {
        var result = host.installed().run("--check", row);

        assertThat(result.rc()).as(result.err()).isZero();
        assertThat(result.out()).isEqualTo("temper-gate: check %s ok\n".formatted(row));
        assertThat(host.systemctlCalls()).as("a check runs no command").isEmpty();
    }

    @Test
    void anEvaluatorWithResidue_is82_andPrintsTheResidue() throws Exception {
        var result = host.write("etc/temper/host-gates.rows", RESIDUE_ROWS).installed().run("--check", "residue-row");

        assertThat(result.rc()).as(result.err()).isEqualTo(82);
        assertThat(result.out()).isEqualTo("residue: a residue line\n");
        assertThat(result.err()).isEqualTo("temper-gate: refuse 82 precondition of residue-row does not hold\n");
    }

    @Test
    void aNonReadRowWithNoEvaluator_is83_asARefusal() throws Exception {
        var result = host.installed().run("--check", "capped-row");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).isEqualTo("temper-gate: refuse 83 row capped-row has no check-form condition\n");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void aReadRow_needsNoEvaluator() throws Exception {
        assertThat(host.installed().run("--check", "drift-read").rc()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sockwatch-stop", "aether-terminate", "v1-closed-read", "controller-hosts-read",
                            "v1-controller-restart", "kiln-stop", "temper-pg-recreate", "s3a-rollback", "temperd-stop",
                            "unseed", "seed-host", "controller-deploy"})
    void aDroppedRowId_is83_withNoEvaluatorReached(String id) throws Exception {
        // a read row would pass (rc 0) if it were looked up: only the dropped-id guard refuses it
        var rows = GateFixture.ROWS + "\nid: %s\nkind: read\nact: gate /usr/local/lib/temper-v2/gate/%s | target: the host\n"
                                       .formatted(id, id);
        var result = host.write("etc/temper/host-gates.rows", rows).installed().run("--check", id);

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("row " + id + " is dropped");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void aDroppedRowId_isRefusedBeforeAnySourceIsRead() throws Exception {
        var result = new GateFixture(dir.resolve("bare")).run("--check", "v1-controller-restart");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("row v1-controller-restart is dropped");
    }

    @Test
    void theWorkerTermFlag_isGone_forEveryRow() throws Exception {
        host.installed();
        assertThat(host.run("--check", "reboot", "--worker-term").rc()).isEqualTo(64);
        assertThat(host.run("--check", "v1-controller-restart", "--worker-term").rc()).isEqualTo(64);
    }
}
