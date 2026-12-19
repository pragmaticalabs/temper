package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// #475 (CTO condition on the 1 GiB exec default): an exec ticket that hits its own limit seals `FAILED(oom)` with cause `oom-own`, never a
/// generic or silent failure; an oom with no window of the run's own is not the exec's fault and reads `LOST(host-oom)`, never `PASSED`.
/// An exec that exits 0 after a child's own OOM kill (`cmd || true`) stays `PASSED`: for exec the command's exit status is the verdict authority
/// and the command swallowed the failure (CTO ruling 12-18, marked guess); the kill stays visible as the record's `deltas.own_oom_kill` and `window`.
class ExecOverItsLimitIsFailedOomTest {
    private static void assertOwnOom(TicketRecord record) {
        var verdict = VerdictRules.verdict(record).unwrap();

        assertThat(verdict.text()).isEqualTo("FAILED(oom)");
        assertThat(CauseTable.cause(record, verdict)).isEqualTo(TicketCause.OOM_OWN);
    }

    @Test
    void anExecKilledByItsOwnLimit_isFailedOomOwn() {
        assertOwnOom(Rec.rec().spec(Specs.execCompile()).exit(Exit.Oom.oom()).window(WindowKills.OWN).build());
    }

    @Test
    void anExecExitedNonZeroWithAnOwnKillAndNoTestcases_isFailedOomOwn() {
        assertOwnOom(Rec.rec().spec(Specs.execCompile()).exited(137).window(WindowKills.OWN).ownOomKill(1).testcases(0, 0).build());
    }

    @Test
    void anExecOomWithAWindowThatIsNotItsOwn_isLostHostOom() {
        var record = Rec.rec().spec(Specs.execCompile()).exit(Exit.Oom.oom()).window(WindowKills.OTHER).build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("LOST(host-oom)");
    }

    @Test
    void anExecExitedZeroAfterAnOwnKill_staysPassed_andTheRecordKeepsTheKill() {
        var record = Rec.rec().spec(Specs.execCompile()).exited(0).window(WindowKills.OWN).ownOomKill(1).testcases(0, 0).build();
        var mapper = ProtocolJson.mapper();
        var read = mapper.readString(mapper.writeAsString(record).unwrap(), TicketRecord.class).unwrap();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("PASSED");
        assertThat(read.deltas().ownOomKill()).as("<<the swallowed own kill is visible in the served record>>").isEqualTo(1L);
        assertThat(read.window()).isEqualTo(WindowKills.OWN);
    }
}
