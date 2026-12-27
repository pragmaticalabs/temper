package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.book.Decision;
import org.pragmatica.temper.v2.agent.book.Refusal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;

/// AD4 (D774): `--exclusive` is offered only to a host whose job book is empty, and the agent resolves
/// `b = min(H, 0.75·MemTotal)` at accept; the record states the resolved `b`. The offer's own `budget` (1 GiB here) is not used.
class ExclusiveBudgetResolvedTest {
    @Test
    void theResolvedBudgetIsHWhenHIsBelowTheScoreBound(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty());
        var offer = BookFixture.exclusive("t00000000001");

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.accepted(offer, 8 * GIB));
    }

    @Test
    void theResolvedBudgetIsThreeQuartersOfMemTotalWhenHIsAboveIt(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root, 100 * GIB), FakeTickets.empty());
        var offer = BookFixture.exclusive("t00000000001");

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.accepted(offer, 12 * GIB));
    }

    @Test
    void anExclusiveOfferIsRefusedWhileTheBookHoldsAnyJob(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty().accepted("acc000000001", 1, GIB));
        var offer = BookFixture.exclusive("t00000000001");

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.refused(offer, Refusal.EXCLUSIVE_NOT_ALONE));
    }

    @Test
    void anExclusiveOfferIsRefusedWhenHIsNotPositive(@TempDir Path root) {
        // Q = 2 GiB: H = 2 - 1 - 1 = 0
        var admission = BookFixture.admission(BookFixture.host(root, 2 * GIB), FakeTickets.empty());
        var offer = BookFixture.exclusive("t00000000001");

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.refused(offer, Refusal.NON_POSITIVE_BUDGET));
    }

    @Test
    void underAMemoryLimitAnExclusiveJobBooksTheLimit(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty());
        var offer = BookFixture.exclusive("t00000000001");

        assertThat(admission.decide(offer, Option.some(4 * GIB)).unwrap()).isEqualTo(Decision.accepted(offer, 4 * GIB));
    }

    @Test
    void aClosedHostRefusesTheExclusiveOffer(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty());
        var offer = BookFixture.exclusive("t00000000001");

        assertThat(admission.decide(offer, Option.some(0L)).unwrap()).isEqualTo(Decision.refused(offer, Refusal.OVER_HEADROOM));
    }

    @Test
    void aNonExclusiveOfferStatesItsOwnBudgetAndAZeroBudgetIsRefused(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root, 100 * GIB, BookFixture.DEFAULT_MEM_TOTAL, Map.of()), FakeTickets.empty());
        var zero = BookFixture.offer("t00000000001", 0);

        assertThat(admission.decide(zero, Option.none()).unwrap()).isEqualTo(Decision.refused(zero, Refusal.NON_POSITIVE_BUDGET));
    }
}
