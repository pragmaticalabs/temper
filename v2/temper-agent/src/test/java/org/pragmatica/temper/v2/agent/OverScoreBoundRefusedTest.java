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

/// AD3 (D760): the agent accepts an offer only when `b <= 0.75·MemTotal`, whatever the headroom. Q = 100 GiB here, so H = 98 GiB
/// and the headroom never decides. This is the agent's own check of the offered `b`; submit's `Spec.parse` check (VR4) is S1's.
class OverScoreBoundRefusedTest {
    @Test
    void anOfferOneByteOverThreeQuartersOfMemTotalIsRefusedWithTheDesignReason(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root, 100 * GIB), FakeTickets.empty());
        var offer = BookFixture.offer("t00000000001", 12 * GIB + 1);
        var decision = admission.decide(offer, Option.none()).unwrap();

        assertThat(decision).isEqualTo(Decision.refused(offer, Refusal.OVER_SCORE_BOUND));
        assertThat(((Decision.Refused) decision).listed().reason()).isEqualTo("budget-over-score-bound");
    }

    @Test
    void anOfferExactlyThreeQuartersOfMemTotalIsAccepted(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root, 100 * GIB), FakeTickets.empty());
        var offer = BookFixture.offer("t00000000001", 12 * GIB);

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.accepted(offer, 12 * GIB));
    }

    @Test
    void theBoundFollowsTheHostsMemTotal(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root, 100 * GIB, 8 * GIB, Map.of()), FakeTickets.empty());
        var offer = BookFixture.offer("t00000000001", 7 * GIB);

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.refused(offer, Refusal.OVER_SCORE_BOUND));
    }
}
