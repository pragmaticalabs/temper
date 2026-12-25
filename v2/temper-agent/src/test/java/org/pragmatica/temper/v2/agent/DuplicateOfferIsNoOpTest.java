package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.pragmatica.temper.v2.agent.memory.Headroom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.Decision;
import org.pragmatica.temper.v2.agent.book.Refusal;
import org.pragmatica.temper.v2.protocol.poll.PollBody;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;
import static org.pragmatica.temper.v2.agent.BookFixture.SEQ;

/// G-h (C-S2-WP3-GAPS), IB1's idempotence (D458) on the agent's side: the book holds each id at most once. The same `(id, seq)`
/// offered again is a no-op that stays listed in `accepted[]` and leaves the budget as it was; a different `seq` for an id in the
/// book (an `accept.json` or a `grant.json`) is refused `id-in-book`. Fixture: H = 8 GiB (see `BookFixture`).
class DuplicateOfferIsNoOpTest {
    @Test
    void theSameOfferDeliveredTwiceLeavesTheBudgetUnchanged(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty().accepted("t00000000001", SEQ, 5 * GIB));
        var offer = BookFixture.offer("t00000000001", 5 * GIB);
        var decision = admission.decide(offer, Option.none()).unwrap();

        assertThat(decision).isEqualTo(Decision.accepted(offer, 5 * GIB));
        assertThat(admission.standing().unwrap().book()).isEqualTo(5 * GIB);
        assertThat(Headroom.free(admission.standing().unwrap().h(), admission.standing().unwrap().book(), Option.none())).isEqualTo(3 * GIB);
    }

    @Test
    void aNoOpStaysListedAndStatesTheBudgetTheBookHolds(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty().accepted("t00000000001", SEQ, 3 * GIB));
        var id = FakeTickets.id("t00000000001");
        var accepted = (Decision.Accepted) admission.decide(BookFixture.offer("t00000000001", 5 * GIB), Option.none()).unwrap();

        assertThat(accepted.record()).isEqualTo(AcceptRecord.acceptRecord(id, SEQ, 3 * GIB));
        assertThat(accepted.listed()).isEqualTo(PollBody.Accepted.accepted(id, SEQ));
    }

    @Test
    void aNewSeqForAnIdWithAnAcceptIsRefusedAsIdInBook(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty().accepted("t00000000001", SEQ, 2 * GIB));
        var offer = BookFixture.reoffer("t00000000001", 2 * GIB, SEQ + 1);

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.refused(offer, Refusal.ID_IN_BOOK));
    }

    @Test
    void aNewSeqWhileGrantJsonExistsIsRefusedAsIdInBook(@TempDir Path root) {
        var tickets = FakeTickets.empty().accepted("t00000000001", SEQ, 2 * GIB).granted("t00000000001", 2 * GIB);
        var admission = BookFixture.admission(BookFixture.host(root), tickets);
        var offer = BookFixture.reoffer("t00000000001", 2 * GIB, SEQ + 1);

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.refused(offer, Refusal.ID_IN_BOOK));
    }

    /// MARKED GUESS: a grant names `b`, not the offer's `seq`, so a grant-only ticket cannot tell a repeat from a new offer; the
    /// agent refuses both (the controller's CAS settles which offer stands).
    @Test
    void anIdWithOnlyAGrantRefusesEveryOffer(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty().granted("g00000000001", 2 * GIB));
        var same = BookFixture.offer("g00000000001", 2 * GIB);
        var newer = BookFixture.reoffer("g00000000001", 2 * GIB, SEQ + 1);

        assertThat(admission.decide(same, Option.none()).unwrap()).isEqualTo(Decision.refused(same, Refusal.ID_IN_BOOK));
        assertThat(admission.decide(newer, Option.none()).unwrap()).isEqualTo(Decision.refused(newer, Refusal.ID_IN_BOOK));
    }

    @Test
    void aRefusedReofferLeavesTheBudgetUnchanged(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty().accepted("t00000000001", SEQ, 2 * GIB));

        admission.decide(BookFixture.reoffer("t00000000001", 2 * GIB, SEQ + 1), Option.none()).unwrap();

        assertThat(admission.standing().unwrap().book()).isEqualTo(2 * GIB);
    }

    @Test
    void aSealedIdIsOutOfTheBookSoItsOfferIsDecidedOnItsMerits(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty().accepted("t00000000001", SEQ, 2 * GIB).sealed("t00000000001"));
        var offer = BookFixture.reoffer("t00000000001", 2 * GIB, SEQ + 1);

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.accepted(offer, 2 * GIB));
    }
}
