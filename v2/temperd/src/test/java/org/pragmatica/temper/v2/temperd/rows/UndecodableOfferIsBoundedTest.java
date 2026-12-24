package org.pragmatica.temper.v2.temperd.rows;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;


/// #556: an `OFFERED` row whose `state_detail` does not decode has no readable offer time. Breaking input: it counted as a fresh offer for
/// ever, so its memory was withheld at every poll and its host was never offered an exclusive ticket. The set is kept by the process, so
/// every test uses its own id.
class UndecodableOfferIsBoundedTest {
    private static final HostName HOST = HostName.hostName("host-a").unwrap();
    private static final Instant FIRST = Instant.parse("2026-12-22T20:00:00Z");

    @Test
    void itsBudget_isWithheldForOneOfferLifetimeFromTheFirstPollThatMetIt_thenReleased() {
        var row = undecodable("uoffer000000");

        assertThat(row.offeredBudget(HOST, at(Duration.ZERO))).isEqualTo(60);
        assertThat(row.offeredBudget(HOST, at(Ticket.OFFER_LIFETIME.minusSeconds(1)))).isEqualTo(60);
        assertThat(row.offeredBudget(HOST, at(Ticket.OFFER_LIFETIME))).isZero();
        assertThat(row.offeredBudget(HOST, at(Duration.ofDays(1)))).isZero();
    }

    @Test
    void eachRow_isBoundedFromItsOwnFirstPoll() {
        assertThat(undecodable("uoffer000001").offeredBudget(HOST, at(Duration.ZERO))).isEqualTo(60);
        assertThat(undecodable("uoffer000002").offeredBudget(HOST, at(Duration.ofMinutes(5)))).isEqualTo(60);
    }

    private static UnreadableRow undecodable(String id) {
        return new UnreadableRow(id, "lane-a", "OFFERED", Option.some("{\"host\":\"host-a\"}"), 5, at(Duration.ZERO), at(Duration.ofDays(1)), 60,
                                 Option.none(), "source-sha256", 1, Option.none());
    }

    private static UtcInstant at(Duration later) {
        return UtcInstant.utcInstant(FIRST.plus(later)).unwrap();
    }
}
