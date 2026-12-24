package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.none;

/// C-SEAL-FINDINGS: the verdict decides what absent findings mean. An `exited(0)` whose findings were not read is never `PASSED`: rule 10
/// reads it `LOST(findings-absent)`, and the cause table's orphaned row (row 5) reads that `orphaned`. Every other outcome does not need the
/// findings and reads as it does with them: a non-zero `rc` is `FAILED(rc)`, the run's own limits and a stop are what they were.
class FindingsAbsentVerdictTest {
    @Test
    void anExitedZeroWithFindingsAbsent_isLostFindingsAbsent_neverPassed() {
        for (var reason : new String[]{"not produced", "no run", "unreadable: reports.xml is cut off"}) {
            var record = Rec.rec().findingsAbsent(reason).build();

            assertThat(VerdictRules.verdict(record).unwrap().text()).as(reason).isEqualTo("LOST(findings-absent)");
            assertThat(VerdictRules.passedRule(record)).as(reason + ": rule 9").isFalse();
            assertThat(VerdictRules.findingsAbsentRule(record)).as(reason + ": rule 10").isTrue();
        }
    }

    @Test
    void theSameRunWithItsFindingsRead_isStillPassed() {
        var record = Rec.rec().build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("PASSED");
        assertThat(VerdictRules.findingsAbsentRule(record)).isFalse();
    }

    @Test
    void rule10IsStillTheLastRuleEvaluated_andNoExistingRuleChangedItsNumber_rule11WasAddedBeforeRule9_rule12BeforeRule6() {
        assertThat(VerdictRules.RULES.stream().map(VerdictRules.Rule::number).toList()).containsExactly(1, 2, 3, 4, 5, 12, 6, 7, 8, 11, 9, 10);
        assertThat(VerdictRules.firstMatch(Rec.rec().findingsAbsent("not produced").build()).unwrap().rule()).isEqualTo(10);
    }

    @Test
    void aNonZeroRcWithFindingsAbsent_isStillFailedRc() {
        var record = Rec.rec().exited(1).findingsAbsent("not produced").build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("FAILED(rc)");
    }

    @Test
    void theRunsOwnLimitsAndAStop_readTheSameWithFindingsAbsent() {
        assertThat(VerdictRules.verdict(Rec.rec().exit(Exit.Timeout.timeout()).rc(none()).findingsAbsent("not produced").build()).unwrap().text()).isEqualTo("FAILED(timeout)");
        assertThat(VerdictRules.verdict(Rec.rec().exit(Exit.Stopped.stopped("SIGKILL").unwrap()).rc(none()).findingsAbsent("not produced").build()).unwrap().text())
                .isEqualTo("LOST(signal)");
        assertThat(VerdictRules.verdict(Rec.rec().exit(Exit.Lost.lost(LostReason.START_FAILED)).rc(none()).findingsAbsent("no run").build()).unwrap().text())
                .isEqualTo("LOST(start-failed)");
    }

    @Test
    void causeRow5_readsLostFindingsAbsentAsOrphaned() {
        var record = Rec.rec().findingsAbsent("not produced").build();
        var verdict = VerdictRules.verdict(record).unwrap();

        assertThat(CauseTable.cause(record, verdict)).isEqualTo(TicketCause.ORPHANED);
        assertThat(CauseTable.ROWS.stream().filter(row -> row.match().apply(record, verdict).isPresent()).findFirst().orElseThrow().number()).isEqualTo(5);
    }

    @Test
    void everyExitWithFindingsAbsent_stillMatchesARule() {
        for (var exit : new Exit[]{Exit.Exited.exited(0), Exit.Exited.exited(1), Exit.Oom.oom(), Exit.Timeout.timeout(), Exit.Lost.lost(LostReason.UNIT_VANISHED)}) {
            var rec = Rec.rec().exit(exit).findingsAbsent("not produced");
            var record = exit instanceof Exit.Exited exited
                         ? rec.exited(exited.rc()).build()
                         : rec.rc(none()).build();

            assertThat(VerdictRules.verdict(record).isSuccess()).as(exit.toString()).isTrue();
        }
    }
}
