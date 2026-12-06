package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.book.Decision;
import org.pragmatica.temper.v2.agent.book.Refusal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;

/// AD3 (D763): `H_ctl_override` may lower the bound and never raise it, so a wrong controller can only under-admit. H = 8 GiB.
class OverrideCannotRaiseTest {
    @Test
    void anOverrideAboveHDoesNotAdmitWhatHRefuses(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty());
        var offer = BookFixture.offer("t00000000001", 9 * GIB);

        assertThat(admission.decide(offer, Option.some(100 * GIB)).unwrap()).isEqualTo(Decision.refused(offer, Refusal.OVER_HEADROOM));
    }

    @Test
    void anOverrideBelowHLowersTheBound(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty());
        var over = BookFixture.offer("t00000000001", 5 * GIB);
        var fits = BookFixture.offer("t00000000002", 4 * GIB);

        assertThat(admission.decide(over, Option.some(4 * GIB)).unwrap()).isEqualTo(Decision.refused(over, Refusal.OVER_HEADROOM));
        assertThat(admission.decide(fits, Option.some(4 * GIB)).unwrap()).isEqualTo(Decision.accepted(fits, 4 * GIB));
    }

    @Test
    void anOverrideEqualToHAdmitsUpToH(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty());
        var offer = BookFixture.offer("t00000000001", 8 * GIB);

        assertThat(admission.decide(offer, Option.some(8 * GIB)).unwrap()).isEqualTo(Decision.accepted(offer, 8 * GIB));
    }
}
