package org.pragmatica.temper.v2.agent.gc;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.book.Admission;

import static org.assertj.core.api.Assertions.assertThat;

/// #258, C-V2-GC-LIMITS (c): a ticket is never collected while its unit can still run. The unit is stopped by `RuntimeMaxSec` = the offer's run deadline, which acceptance refuses above `Admission.DEADLINE_MAX_SECONDS` (D_max),
/// so L_gc (`GcPlan.TICKET_LIFE`, aged from the accept) must exceed D_max by `GcPlan.RUN_MARGIN`: the time from the accept to the unit's start, the stop and the seal's retries.
class GcLimitsTest {
    @Test
    void ticketLifeExceedsTheLongestRunDeadlinePlusTheMargin() {
        var dMax = Duration.ofSeconds(Admission.DEADLINE_MAX_SECONDS);

        assertThat(GcPlan.TICKET_LIFE).isGreaterThan(dMax.plus(GcPlan.RUN_MARGIN));
    }

    @Test
    void theUploadAlarmComesBeforeTheCollection() {
        assertThat(GcPlan.T_UPLOAD).isLessThan(GcPlan.TICKET_LIFE);
    }
}
