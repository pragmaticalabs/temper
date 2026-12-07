package org.pragmatica.temper.v2.temperd.agents;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// TicketLogRecordTamperTest (delta-log-laneclose 1.5): `records.raw` with its archive sha256 changed to another archive's, the hashes left as
/// they were. The archive row of the ticket is intact and `raw` names the other one, so only the recomputed hash of `raw` can refuse it: the
/// answer is 500 `record-chain-broken`, never a log chosen by the name `raw` carries.
class TicketLogRecordTamperTest extends TicketLogTestBase {
    @Test
    void anArchiveNameChangedInRaw_isABrokenChain_notAnotherTicketsLog() throws Exception {
        arrangeIngested();
        var other = archiveOf("another ticket's log\n");

        sql("UPDATE records SET raw = convert_to(replace(convert_from(raw, 'UTF8'), '" + sha256(archive) + "', '" + sha256(other)
            + "'), 'UTF8') WHERE id = '" + ID + "'");

        var answer = log(ID);

        assertThat(answer.statusCode()).isEqualTo(500);
        assertThat(answer.body()).contains("record-chain-broken(").doesNotContain("another ticket's log");
    }
}
