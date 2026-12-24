package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.Rebook;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// temper#596: a job ended because it hung is `LOST(no-output)`, whatever else its record holds, with a cause of its own that is booked again once, as `LOST(start-failed)` is.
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
    void neitherAFailedTestNorAKillTakesItOver() {
        assertThat(verdict(Rec.rec().exited(10).cause("no-output").testcases(40, 3).build())).isEqualTo("LOST(no-output)");
        assertThat(verdict(Rec.rec().exited(10).cause("no-output").window(WindowKills.OWN).ownOomKill(1).build())).isEqualTo("LOST(no-output)");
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
}
