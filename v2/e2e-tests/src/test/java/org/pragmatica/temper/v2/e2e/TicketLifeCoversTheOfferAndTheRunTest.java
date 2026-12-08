package org.pragmatica.temper.v2.e2e;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.book.Admission;
import org.pragmatica.temper.v2.agent.gc.GcPlan;
import org.pragmatica.temper.v2.controller.Ticket;

import static org.assertj.core.api.Assertions.assertThat;

/// #286 follow-up (c), C-V2-GC-LIMITS: the agent collects a ticket `GcPlan.TICKET_LIFE` (L_gc) after its `accept.json`, and a unit it accepted can run for `Admission.DEADLINE_MAX_SECONDS` (D_max, `RuntimeMaxSec`). The gap from the
/// accept to the unit's start is not bounded by the agent alone: the controller re-offers a ticket whose offer lapsed after `Ticket.OFFER_LIFETIME`, so a ticket can be accepted by one answer and started after a later one.
/// The bound that holds the ticket for the whole of it: OFFER_LIFETIME + D_max + RUN_MARGIN < L_gc. The constants live in the controller (OFFER_LIFETIME), the agent's admission (D_max) and the agent's plan (L_gc, RUN_MARGIN),
/// which depend on neither the other, so this module, which depends on both, is the one place that can state the sum.
class TicketLifeCoversTheOfferAndTheRunTest {
    @Test
    void theOfferLifetimePlusTheLongestRunPlusTheMarginIsShorterThanTheTicketLife() {
        var dMax = Duration.ofSeconds(Admission.DEADLINE_MAX_SECONDS);
        var needed = Ticket.OFFER_LIFETIME.plus(dMax).plus(GcPlan.RUN_MARGIN);

        assertThat(needed).as("OFFER_LIFETIME %s + D_max %s + RUN_MARGIN %s", Ticket.OFFER_LIFETIME, dMax, GcPlan.RUN_MARGIN).isLessThan(GcPlan.TICKET_LIFE);
    }
}
