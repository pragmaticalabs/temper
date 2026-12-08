package org.pragmatica.temper.v2.temperd.agents;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.temperd.rows.Archives;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.io.TimeSpan.timeSpan;

/// TicketLogMissingVsExpiredTest (M6, delta-log-laneclose 1.5): an archive that expired by retention answers 410 `log-expired`; an archive
/// whose row is gone answers 500 `archive-missing`. The two are never the same answer: only the first is a state the system put there.
class TicketLogMissingVsExpiredTest extends TicketLogTestBase {
    @Test
    void theRowDeleted_is500ArchiveMissing_andTheRowExpired_is410LogExpired() throws Exception {
        arrangeIngested();
        sql("UPDATE tickets SET submitted_at = now() - interval '400 days' WHERE id = '" + ID + "'");
        Archives.expire(connector(), Instant.now().minus(30, ChronoUnit.DAYS)).await(timeSpan(15).seconds()).unwrap();

        var expired = log(ID);

        sql("DELETE FROM archives WHERE id = '" + ID + "'");
        var missing = log(ID);

        assertThat(expired.statusCode()).isEqualTo(410);
        assertThat(expired.body()).contains("log-expired(");
        assertThat(missing.statusCode()).isEqualTo(500);
        assertThat(missing.body()).contains("archive-missing");
    }
}
