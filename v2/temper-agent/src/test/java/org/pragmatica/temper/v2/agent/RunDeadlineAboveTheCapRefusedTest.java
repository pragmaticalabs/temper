package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.book.Admission;
import org.pragmatica.temper.v2.agent.book.Decision;
import org.pragmatica.temper.v2.agent.book.Refusal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;

/// #258, C-V2-GC-LIMITS (c): a unit that can still run is never collected, so the agent accepts no run deadline above D_max (`Admission.DEADLINE_MAX_SECONDS`): `RuntimeMaxSec` is the offer's deadline, and the
/// collection's limit exceeds D_max by `GcPlan.RUN_MARGIN` (`GcLimitsTest`). Production caller: `HostBook` decides every offer through `Admission.decide`.
class RunDeadlineAboveTheCapRefusedTest {
    @Test
    void anOfferAtTheCapIsAcceptedAndOneSecondAboveItIsRefused(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty());
        var at = BookFixture.offer("t00000000001", GIB, false, Option.some(Admission.DEADLINE_MAX_SECONDS));
        var above = BookFixture.offer("t00000000002", GIB, false, Option.some(Admission.DEADLINE_MAX_SECONDS + 1));

        assertThat(admission.decide(at, Option.none()).unwrap()).isEqualTo(Decision.accepted(at, GIB));
        assertThat(admission.decide(above, Option.none()).unwrap()).isEqualTo(Decision.refused(above, Refusal.RUN_DEADLINE_OVER_MAX));
    }

    @Test
    void theRefusalIsDecidedBeforeAnyHostFileIsRead(@TempDir Path root) {
        var admission = Admission.admission(FakeHost.under(root).files(), org.pragmatica.temper.v2.agent.adapter.BookStores.jsonStore(FakeTickets.empty()), BookFixture.AGENT_CG, BookFixture.A).unwrap();
        var above = BookFixture.offer("t00000000001", GIB, false, Option.some(Integer.MAX_VALUE));

        assertThat(admission.decide(above, Option.none()).unwrap()).isEqualTo(Decision.refused(above, Refusal.RUN_DEADLINE_OVER_MAX));
    }

    @Test
    void anOfferWithNoDeadlineIsStillRefusedAsNoDeadline(@TempDir Path root) {
        var admission = BookFixture.admission(BookFixture.host(root), FakeTickets.empty());
        var none = BookFixture.offer("t00000000001", GIB, false, Option.none());

        assertThat(admission.decide(none, Option.none()).unwrap()).isEqualTo(Decision.refused(none, Refusal.NO_RUN_DEADLINE));
    }
}
