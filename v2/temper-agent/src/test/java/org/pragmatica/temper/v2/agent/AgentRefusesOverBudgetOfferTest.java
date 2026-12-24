package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.Map;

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

/// AD3 (D760-762): the agent accepts an offer only when `book + b <= min(H, H_ctl_override)`, with `H` read at that moment.
/// Fixture: H = 8 GiB (see `BookFixture`). The offers here carry a run deadline and fit the 0.75·MemTotal bound, so the
/// headroom is the only rule in play.
class AgentRefusesOverBudgetOfferTest {
    @Test
    void anOfferOneByteOverTheFreeHeadroomIsRefused(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty());
        var offer = BookFixture.offer("t00000000001", 8 * GIB + 1);

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.refused(offer, Refusal.OVER_HEADROOM));
    }

    @Test
    void anOfferExactlyTheFreeHeadroomIsAccepted(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty());
        var offer = BookFixture.offer("t00000000001", 8 * GIB);

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.accepted(offer, 8 * GIB));
    }

    @Test
    void theDecisionsCarryTheOffersIdAndSeqAndTheStatedBudget(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty());
        var id = FakeTickets.id("t00000000001");
        var accepted = (Decision.Accepted) admission.decide(BookFixture.offer("t00000000001", 8 * GIB), Option.none()).unwrap();
        var refused = (Decision.Refused) admission.decide(BookFixture.offer("t00000000001", 9 * GIB), Option.none()).unwrap();

        assertThat(accepted.record()).isEqualTo(AcceptRecord.acceptRecord(id, BookFixture.SEQ, 8 * GIB));
        assertThat(accepted.listed()).isEqualTo(PollBody.Accepted.accepted(id, BookFixture.SEQ));
        assertThat(refused.listed()).isEqualTo(PollBody.Refused.refused(id, "over-headroom"));
    }

    @Test
    void theBookCountsAgainstTheBound(@TempDir Path root) {
        // book = 3 GiB accepted + 2 GiB running = 5 GiB, free = 3 GiB
        var host = BookFixture.host(root, BookFixture.DEFAULT_QUEUE_MAX, BookFixture.DEFAULT_MEM_TOTAL, Map.of("run000000001", 2 * GIB));
        var tickets = FakeTickets.empty().accepted("acc000000001", 1, 3 * GIB).granted("run000000001", 2 * GIB);
        var admission = BookFixture.admission(host, tickets);
        var fits = BookFixture.offer("t00000000001", 3 * GIB);
        var over = BookFixture.offer("t00000000002", 3 * GIB + 1);

        assertThat(admission.decide(fits, Option.none()).unwrap()).isEqualTo(Decision.accepted(fits, 3 * GIB));
        assertThat(admission.decide(over, Option.none()).unwrap()).isEqualTo(Decision.refused(over, Refusal.OVER_HEADROOM));
    }

    @Test
    void theBoundIsReadAtEachDecision(@TempDir Path root) {
        var host = BookFixture.host(root);
        var admission = BookFixture.admission(host, FakeTickets.empty());
        var offer = BookFixture.offer("t00000000001", 4 * GIB);

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.accepted(offer, 4 * GIB));
        // the residue grows to 6 GiB after that decision: H = 10 - 1 - 6 = 3 GiB
        BookFixture.queuePinned(host, 8 * GIB);
        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.refused(offer, Refusal.OVER_HEADROOM));
    }

    @Test
    void theStandingReportsFreeAsHMinusTheBookAndTheResidue(@TempDir Path root) {
        var host = BookFixture.host(root, BookFixture.DEFAULT_QUEUE_MAX, BookFixture.DEFAULT_MEM_TOTAL, Map.of("run000000001", 2 * GIB));
        var standing = BookFixture.admission(host, FakeTickets.empty().accepted("acc000000001", 1, 3 * GIB).granted("run000000001", 2 * GIB)).standing().unwrap();

        assertThat(standing.h()).isEqualTo(8 * GIB);
        assertThat(standing.residue()).isEqualTo(BookFixture.HOLDER);
        assertThat(standing.book()).isEqualTo(5 * GIB);
        assertThat(Headroom.free(standing.h(), standing.book(), Option.none())).isEqualTo(3 * GIB);
    }
}
