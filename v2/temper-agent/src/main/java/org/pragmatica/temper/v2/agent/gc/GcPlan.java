package org.pragmatica.temper.v2.agent.gc;

import java.time.Duration;
import java.time.Instant;
import java.util.List;


/// The deletions due at `now` (pure; WP6, TK5). STUB for the red run: nothing is ever due.
public sealed interface GcPlan {
    Duration TICKET_LIFE = Duration.ofDays(7);

    static List<GcTarget> plan(Instant now, Duration keep, List<GcTicket> tickets) {
        return List.of();
    }

    record unused() implements GcPlan {}
}
