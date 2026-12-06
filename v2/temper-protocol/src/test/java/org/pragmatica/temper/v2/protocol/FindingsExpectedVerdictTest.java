package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// C-SEAL-FINDINGS-A: findings are required only when the spec expects them (it runs the test phase or a test goal). An `exited(0)` of a unit whose
/// spec expects none, with findings absent, is `PASSED`; the same record of a spec that expects them is `LOST(findings-absent)`, as before; and the same
/// run with its findings read is `PASSED` either way. The verdict reads the record's own spec, so a stored record decides the same wherever it is read.
class FindingsExpectedVerdictTest {
    private static final String NOT_EXPECTED = "not expected";

    @Test
    void anExecUnitThatRunsNoTestGoal_exitedZeroWithFindingsAbsent_isPassed() {
        var record = Rec.rec().spec(Specs.execCompile()).findingsAbsent(NOT_EXPECTED).build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("PASSED");
        assertThat(VerdictRules.firstMatch(record).unwrap().rule()).isEqualTo(9);
    }

    @Test
    void aBuildThatStopsBeforeTheTestPhase_exitedZeroWithFindingsAbsent_isPassed() {
        var record = Rec.rec().spec(Specs.buildCompile()).findingsAbsent(NOT_EXPECTED).build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("PASSED");
    }

    @Test
    void aTestPhaseOrATestGoal_exitedZeroWithFindingsAbsent_isStillLostFindingsAbsent() {
        for (var spec : new Spec[]{Specs.buildVerify(), Specs.buildSurefireGoal(), Specs.execVerify(), Specs.mutate()}) {
            for (var reason : new String[]{"not produced", "unreadable: reports.xml is cut off"}) {
                var record = Rec.rec().spec(spec).findingsAbsent(reason).build();

                assertThat(VerdictRules.verdict(record).unwrap().text()).as(spec.kind() + " " + spec.args() + " " + reason).isEqualTo("LOST(findings-absent)");
                assertThat(VerdictRules.firstMatch(record).unwrap().rule()).isEqualTo(10);
            }
        }
    }

    @Test
    void aTestGoalWithItsFindingsRead_isPassed_asBefore() {
        var record = Rec.rec().spec(Specs.buildVerify()).build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("PASSED");
        assertThat(VerdictRules.firstMatch(record).unwrap().rule()).isEqualTo(9);
    }

    @Test
    void aRecordWhoseSpecIsNotKnown_withFindingsAbsent_isStillLost_soNothingPassesByOmission() {
        var record = Rec.rec().findingsAbsent("not produced").build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("LOST(findings-absent)");
    }

    @Test
    void whatTheSpecDoesNotExpect_neverTurnsAFailureIntoAPass() {
        var record = Rec.rec().spec(Specs.execCompile()).exited(1).findingsAbsent(NOT_EXPECTED).build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("FAILED(rc)");
    }
}
