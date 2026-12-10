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

/// WP11 (gap-triage row 27): builds run with `--net host` until AD7 (the isolated path) lands, so the agent fails closed on an
/// offer whose Spec says `net = isolated`: it is refused, never accepted, and the refusal is a decision, not a read of the host.
class IsolatedOfferRefusedTest {
    @Test
    void anIsolatedOfferIsRefusedOnAHostWithRoomAndNoHostFilesAreRead(@TempDir Path root) {
        // the root holds no files: a decision that read the host would fail, not refuse
        var admission = Admission.admission(FakeHost.under(root).files(), BookStores.jsonStore(FakeTickets.empty()), BookFixture.AGENT_CG, BookFixture.A).unwrap();
        var offer = BookFixture.isolated("t00000000001", GIB, false);

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.refused(offer, Refusal.NET_ISOLATED_UNSUPPORTED));
    }

    @Test
    void theSameOfferWithNetHostIsAcceptedOnTheSameHost(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty());
        var offer = BookFixture.offer("t00000000001", GIB);

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.accepted(offer, GIB));
    }

    @Test
    void anExclusiveIsolatedOfferIsRefusedToo(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty());
        var offer = BookFixture.isolated("t00000000001", GIB, true);

        assertThat(admission.decide(offer, Option.none()).unwrap()).isEqualTo(Decision.refused(offer, Refusal.NET_ISOLATED_UNSUPPORTED));
    }

    @Test
    void theRefusalIsListedUnderRefusedWithTheAdoptedSpelling(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty());
        var offer = BookFixture.isolated("t00000000001", GIB, false);

        assertThat(admission.decide(offer, Option.none()).unwrap()).isInstanceOfSatisfying(Decision.Refused.class,
                                                                                           refused -> assertThat(refused.listed().reason()).isEqualTo("net-isolated-unsupported")
                                                                                                                      .isNotEqualTo("over-headroom"));
    }
}
