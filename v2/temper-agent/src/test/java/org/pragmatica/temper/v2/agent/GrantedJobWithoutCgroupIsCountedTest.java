package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.book.Decision;
import org.pragmatica.temper.v2.agent.book.Refusal;

import org.pragmatica.temper.v2.agent.memory.Headroom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.pragmatica.temper.v2.agent.BookFixture.GIB;
import static org.pragmatica.temper.v2.agent.BookFixture.SEQ;
import static org.assertj.core.api.Assertions.assertThat;


/// D761 (book = sum b over unsealed accept/grant), IB1 steps 4-6: a granted job whose cgroup is not there (`grant.json` written
/// and the unit not started, or the unit gone before the seal) pins nothing in the queue slice, so it subtracts nothing from the
/// residue, and it counts its granted size in the book. It is never a failure of the decision. A cgroup that is there and cannot
/// be read stays a failure (`UnreadableInputAcceptsNothingTest`). Fixture: no job cgroup, H = 8 GiB (see `BookFixture`).
class GrantedJobWithoutCgroupIsCountedTest {
    @Test
    void aGrantedJobWithNoCgroupCountsItsGrantedSizeAndSubtractsNoResidue(@TempDir Path root) {
        var standing = BookFixture.admission(BookFixture.host(root),
                                             FakeTickets.empty().granted("g00000000001", 3 * GIB))
                                  .standing()
                                  .unwrap();

        assertThat(standing.residue()).isEqualTo(BookFixture.HOLDER);
        assertThat(standing.h()).isEqualTo(8 * GIB);
        assertThat(standing.book()).isEqualTo(3 * GIB);
        assertThat(Headroom.free(standing.h(), standing.book(), Option.none())).isEqualTo(5 * GIB);
    }

    @Test
    void anOfferThatFitsBesideItIsAccepted(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root),
                                              FakeTickets.empty().granted("g00000000001", 3 * GIB));
        var offer = BookFixture.offer("t00000000001", 5 * GIB);

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.accepted(offer, 5 * GIB));
    }

    @Test
    void anOfferThatDoesNotFitBesideItIsRefusedNotFailed(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root),
                                              FakeTickets.empty().granted("g00000000001", 3 * GIB));
        var offer = BookFixture.offer("t00000000001", 5 * GIB + 1);

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.refused(offer,
                                                                                               Refusal.OVER_HEADROOM));
    }

    @Test
    void aJobWithAcceptAndGrantAndNoCgroupCountsOnce(@TempDir Path root) {
        var standing = BookFixture.admission(BookFixture.host(root),
                                             FakeTickets.empty().accepted("a00000000001", SEQ, 2 * GIB).granted("a00000000001", 2 * GIB))
                                  .standing()
                                  .unwrap();

        assertThat(standing.book()).isEqualTo(2 * GIB);
        assertThat(standing.residue()).isEqualTo(BookFixture.HOLDER);
    }
}
