package org.pragmatica.temper.v2.agent.gc;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;


/// The deletions due at `now` (pure; WP6, TK5, C-S4H-GC-POM item 1). A ticket's workspace `ws/<id>` goes `keep` after its acknowledgement and its ticket directory `tickets/<id>` [#TICKET_LIFE] after it.
/// A ticket whose acknowledgement is unknown is never deleted, and a clock before the acknowledgement makes nothing due. There is no bundle target and no mirror target: neither is a ticket's.
public sealed interface GcPlan {
    Duration TICKET_LIFE = Duration.ofDays(7);

    static List<GcTarget> plan(Instant now, Duration keep, List<GcTicket> tickets) {
        return tickets.stream()
                      .flatMap(ticket -> own(now, keep, ticket))
                      .toList();
    }

    private static Stream<GcTarget> own(Instant now, Duration keep, GcTicket ticket) {
        return ticket.acknowledgedAt()
                     .map(ack -> Stream.concat(due(now,
                                                   ack.plus(keep),
                                                   new GcTarget.Workspace(ticket.id())),
                                               due(now,
                                                   ack.plus(TICKET_LIFE),
                                                   new GcTarget.TicketDir(ticket.id()))))
                     .or(Stream.empty());
    }

    private static Stream<GcTarget> due(Instant now, Instant at, GcTarget target) {
        return now.isBefore(at)
               ? Stream.empty()
               : Stream.of(target);
    }

    record unused() implements GcPlan {}
}
