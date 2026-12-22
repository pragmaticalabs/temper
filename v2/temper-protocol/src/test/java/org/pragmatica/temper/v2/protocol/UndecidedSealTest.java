package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;

import static org.assertj.core.api.Assertions.assertThat;

/// #461, C-461-1: sealing is total. A record no rule matches seals as `UNDECIDED` with the version of the table that failed to match it,
/// never as an error; `UNDECIDED` reads as `INCOMPLETE`, exit 15, and its cause is `undecided`. Breaking input: a rule table with no rule.
class UndecidedSealTest {
    @Test
    void sealedBy_noRuleMatches_isUndecidedAtTheCurrentRulesVersion() {
        var stored = VerdictRules.sealedBy(List.of(), Rec.rec().exited(0).build());

        assertThat(stored.verdict()).isEqualTo(Verdict.Undecided.undecided());
        assertThat(stored.verdictRulesVersion()).isEqualTo(VerdictRules.VERDICT_RULES_VERSION);
    }

    @Test
    void sealed_aMatchedRecord_keepsItsRuleVerdict() {
        var stored = VerdictRules.sealed(Rec.rec().exited(0).testcases(2, 0).build());

        assertThat(stored.verdict().text()).isEqualTo("PASSED");
    }

    @Test
    void undecided_isReadFromItsWireForm() {
        assertThat(Verdict.verdict("UNDECIDED").unwrap()).isEqualTo(Verdict.Undecided.undecided());
        assertThat(Verdict.Undecided.undecided().text()).isEqualTo("UNDECIDED");
    }

    @Test
    void undecided_isIncompleteWithExit15() {
        assertThat(ExitCodes.outcomeOf(Verdict.Undecided.undecided())).isEqualTo(WaitOutcome.INCOMPLETE);
        assertThat(ExitCodes.exitCode(Verdict.Undecided.undecided())).isEqualTo(15);
    }

    @Test
    void undecided_hasTheUndecidedCause() {
        assertThat(TicketCause.ticketCause("undecided").unwrap()).isEqualTo(TicketCause.UNDECIDED);
    }
}
