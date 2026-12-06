package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitEnd;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

import static org.assertj.core.api.Assertions.assertThat;

/// L2 (C-V209-ACCEPT, C-S6-SPLIT G6), the wait side. Failure input "a red control": the unit exited with control-red's code and its
/// record holds no kill verdict. The verdict is `FAILED(control-red)`, the wait ends with that outcome's own code (16), distinct from
/// failed (10) and incomplete (15). A record that claims control-red but carries a kill verdict is not read as control-red.
class ControlRedWaitTest {
    private static MutateBlock noRows() {
        return MutateBlock.mutateBlock(List.of()).unwrap();
    }

    private static MutateBlock oneKill() {
        return MutateBlock.mutateBlock(List.of(MutantRow.mutantRow("m1", MutantOutcome.RED))).unwrap();
    }

    @Test
    void aRedControlRecord_readsFailedControlRed_withZeroKillVerdicts() {
        var record = Rec.rec().spec(Specs.mutate()).exited(16).mutate(noRows()).build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("FAILED(control-red)");
        assertThat(record.mutate().unwrap().rows().values().stream().filter(MutantOutcome::carriesVerdict)).isEmpty();
    }

    @Test
    void aRedControlRecord_waitsWithControlRedsOwnCode() {
        assertThat(Verdict.verdict("FAILED(control-red)").isSuccess()).as("control-red is a known failure kind").isTrue();
        var verdict = Verdict.verdict("FAILED(control-red)").unwrap();
        var subject = Subjects.ticket("t00000000001", ExitCodes.outcomeOf(verdict), verdict);

        var result = WaitResult.waitResult(WaitEnd.ALL_TERMINAL, List.of(subject), List.of(), Subjects.READ, Subjects.READ).unwrap();

        assertThat(ExitCodes.outcomeOf(verdict)).isEqualTo(WaitOutcome.CONTROL_RED);
        assertThat(result.code()).isEqualTo(16);
        assertThat(result.code()).isNotIn(10, 15, 0);
    }

    @Test
    void aMutateRecordExited16_thatCarriesAKillVerdict_isNotControlRed() {
        var record = Rec.rec().spec(Specs.mutate()).exited(16).mutate(oneKill()).build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("FAILED(rc)");
    }

    @Test
    void aBuildRecordExited16_isAnOrdinaryFailedRc() {
        var record = Rec.rec().spec(Specs.buildVerify()).exited(16).build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("FAILED(rc)");
        assertThat(ExitCodes.exitCode(VerdictRules.verdict(record).unwrap())).isEqualTo(10);
    }
}
