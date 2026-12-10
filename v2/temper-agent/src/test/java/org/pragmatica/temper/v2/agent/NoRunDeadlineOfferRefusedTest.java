package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.Admission;
import org.pragmatica.temper.v2.agent.book.Decision;
import org.pragmatica.temper.v2.agent.book.Refusal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;

/// C-S11-DEADLINE: every unit starts bounded, so the agent refuses an offer whose Spec has no run deadline (AD3's offer check).
/// `Offer.deadline` is the queue's expiry and never stands in for it.
class NoRunDeadlineOfferRefusedTest {
    @Test
    void anOfferWhoseSpecHasNoRunDeadlineIsRefusedOnAHostWithRoomAndNoHostFilesAreRead(@TempDir Path root) {
        // the root holds no files: a decision that read the host would fail, not refuse
        var admission = Admission.admission(FakeHost.under(root).files(), BookStores.jsonStore(FakeTickets.empty()), BookFixture.AGENT_CG, BookFixture.A).unwrap();
        var offer = BookFixture.offer("t00000000001", GIB, false, Option.none());

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.refused(offer, Refusal.NO_RUN_DEADLINE));
    }

    @Test
    void theSameOfferWithARunDeadlineIsAcceptedOnTheSameHost(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty());
        var offer = BookFixture.offer("t00000000001", GIB, false, Option.some(600));

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.accepted(offer, GIB));
    }

    @Test
    void anExclusiveOfferWithoutARunDeadlineIsRefusedToo(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty());
        var offer = BookFixture.offer("t00000000001", GIB, true, Option.none());

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.refused(offer, Refusal.NO_RUN_DEADLINE));
    }
}
