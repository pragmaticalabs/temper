package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.Rebook;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// temper#596: a job ended because it hung is `LOST(no-output)`, booked again once, only when no test can have run (the cause `no-output`); else (`no-output-in-tests`) it is `FAILED(no-output)`, the product's, and never booked again: a hanging test must not read as the host's fault.
class NoOutputVerdictTest {
    private static String verdict(TicketRecord record) {
        return VerdictRules.verdict(record).unwrap().text();
    }

    @Test
    void theNamedCauseUnderANonZeroExitIsLost() {
        assertThat(verdict(Rec.rec().exited(10).cause("no-output").build())).isEqualTo("LOST(no-output)");
        assertThat(verdict(Rec.rec().exited(10).cause("no-output; window unreadable: x").build())).isEqualTo("LOST(no-output)");
    }

    @Test
    void aHangThatMayBeATestsIsFailed() {
        assertThat(verdict(Rec.rec().exited(10).cause("no-output-in-tests").build())).isEqualTo("FAILED(no-output)");
        assertThat(verdict(Rec.rec().exited(10).cause("no-output-in-tests; window unreadable: x").testcases(40, 3).build())).isEqualTo("FAILED(no-output)");
        assertThat(verdict(Rec.rec().exited(0).cause("no-output-in-tests").build())).isEqualTo("PASSED");
    }

    @Test
    void aFailedTestOnRecordIsNeverHidden() {
        assertThat(verdict(Rec.rec().exited(10).cause("no-output").testcases(40, 3).build())).isEqualTo("FAILED(tests)");
    }

    @Test
    void aKillThatExplainsTheHangNamesIt() {
        assertThat(verdict(Rec.rec().exited(10).cause("no-output-in-tests").window(WindowKills.OWN).ownOomKill(1).build())).isEqualTo("FAILED(oom)");
        assertThat(verdict(Rec.rec().exited(10).cause("no-output-in-tests").window(WindowKills.HOST_OOM).build())).isEqualTo("LOST(host-oom)");
        assertThat(verdict(Rec.rec().exited(10).cause("no-output").window(WindowKills.HOST_OOM).build())).isEqualTo("LOST(no-output)");
    }

    @Test
    void theExitAloneSaysNothing() {
        assertThat(verdict(Rec.rec().exited(10).build())).isEqualTo("FAILED(rc)");
    }

    @Test
    void itsCauseIsItsOwn_andIsBookedAgainOnce() {
        var record = Rec.rec().exited(10).cause("no-output").build();
        var cause = CauseTable.cause(record, VerdictRules.verdict(record).unwrap());

        assertThat(cause.text()).isEqualTo("no-output");
        assertThat(cause.rebook()).isEqualTo(Rebook.ONCE).isEqualTo(TicketCause.ORPHANED.rebook());
        assertThat(LostReason.lostReason("no-output").isSuccess()).isTrue();
    }

    /// Also on a disk that ran low, whose own row would book it on another host.
    @Test
    void theFailedSideIsTheProducts_andIsNeverBookedAgain() {
        var records = List.of(Rec.rec().exited(10).cause("no-output-in-tests").build(), Rec.rec().exited(10).cause("no-output-in-tests").disk(1).build());

        assertThat(records).extracting(record -> CauseTable.cause(record, VerdictRules.verdict(record).unwrap())).containsOnly(TicketCause.PRODUCT);
        assertThat(TicketCause.PRODUCT.rebook()).isEqualTo(Rebook.NO);
        assertThat(Verdict.verdict("FAILED(no-output)").isSuccess()).isTrue();
    }
}
