package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;

import static org.assertj.core.api.Assertions.assertThat;

/// MU2 (design-v2-r2.md:566-567) on the wait side: a mutate unit that refused its job before the control (a definitions file absent or
/// outside the workspace, C-S6-DEFS) exits 12 with no kill verdict, and its record reads `REFUSED(preflight-undecided)`, code 12, not
/// `FAILED(rc)`. Failure inputs: the same exit of a build unit, and of a mutate unit that holds a kill row, are ordinary `FAILED(rc)`.
class PreflightRefusedVerdictTest {
    private static MutateBlock noRows() {
        return MutateBlock.mutateBlock(List.of()).unwrap();
    }

    @Test
    void aMutateRecordExited12WithNoKill_readsRefusedPreflightUndecided_withCode12() {
        assertThat(Verdict.verdict("REFUSED(preflight-undecided)").isSuccess()).as("preflight-undecided is a known refusal").isTrue();
        var record = Rec.rec().spec(Specs.mutate()).exited(12).mutate(noRows()).build();

        var verdict = VerdictRules.verdict(record).unwrap();

        assertThat(verdict.text()).isEqualTo("REFUSED(preflight-undecided)");
        assertThat(ExitCodes.exitCode(verdict)).isEqualTo(12);
    }

    @Test
    void aMutateRecordExited12WithNoBlockAtAll_readsTheSame() {
        var record = Rec.rec().spec(Specs.mutate()).exited(12).build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("REFUSED(preflight-undecided)");
    }

    @Test
    void aMutateRecordExited12ThatCarriesAKillRow_isOrdinaryFailedRc() {
        var block = MutateBlock.mutateBlock(List.of(MutantRow.mutantRow("m1", MutantOutcome.RED))).unwrap();
        var record = Rec.rec().spec(Specs.mutate()).exited(12).mutate(block).build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("FAILED(rc)");
    }

    @Test
    void aBuildRecordExited12_isOrdinaryFailedRc() {
        var record = Rec.rec().spec(Specs.buildVerify()).exited(12).build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("FAILED(rc)");
        assertThat(ExitCodes.exitCode(VerdictRules.verdict(record).unwrap())).isEqualTo(10);
    }
}
