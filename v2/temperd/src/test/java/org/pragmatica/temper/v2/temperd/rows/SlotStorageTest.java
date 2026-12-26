package org.pragmatica.temper.v2.temperd.rows;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.Submission;
import org.pragmatica.temper.v2.controller.TicketState;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;

/// temper#624: the slot mark of an offered or running row, and the forecast read from a ticket row.
class SlotStorageTest {
    private static HostName bigboy() {
        return HostName.hostName("bigboy").unwrap();
    }

    private static UtcInstant at() {
        return UtcInstant.utcInstant("2026-12-26T05:00:00Z").unwrap();
    }

    @Test
    void theSlotMark_isStored_andReadBack() {
        var offered = Offered.offered(bigboy(), 1, 2, at(), true);
        var running = Running.running(bigboy(), 1, true, Option.some(at()), true);

        for (var state : new TicketState[]{offered, running}) {
            var columns = StateCodec.encode(state).unwrap();

            assertThat(columns.detail()).contains("\"slot\":true");
            assertThat(StateCodec.decode(columns.state(), columns.detail()).unwrap()).isEqualTo(state);
        }
    }

    @Test
    void anUnmarkedRow_hasNoSlotKey() {
        assertThat(StateCodec.encode(Offered.offered(bigboy(), 1, 2, at())).unwrap().detail()).doesNotContain("slot");
        assertThat(StateCodec.encode(Running.running(bigboy(), 1, false, Option.some(at()))).unwrap().detail()).doesNotContain("slot");
    }

    @Test
    void theForecastPeak_isTheLearnedBooking_orTheBudget_andNeverAboveIt() {
        assertThat(forecast(Option.some(true), Option.some(3L))).isEqualTo(Option.some(Submission.Forecast.forecast(3, true)));
        assertThat(forecast(Option.some(false), Option.none())).isEqualTo(Option.some(Submission.Forecast.forecast(8, false)));
        assertThat(forecast(Option.some(false), Option.some(20L))).isEqualTo(Option.some(Submission.Forecast.forecast(8, false)));
        assertThat(forecast(Option.none(), Option.some(3L))).isEqualTo(Option.none());
    }

    private static Option<Submission.Forecast> forecast(Option<Boolean> small, Option<Long> learned) {
        return TicketRows.Forecasted.forecasted(small, learned).forecast(8);
    }
}
