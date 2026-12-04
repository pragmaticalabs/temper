package org.pragmatica.temper.v2.agent.gc;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;


/// The deletions due at `now` (pure; WP6, TK5). A ticket's workspace goes `keep` after its acknowledgement and its ticket directory
/// [#TICKET_LIFE] after it; a bundle goes [#TICKET_LIFE] after the last ticket naming it was sealed, and only when every
/// ticket naming it is sealed and acknowledged (G16). A ticket whose acknowledgement is unknown is never deleted, and a clock
/// before the acknowledgement makes nothing due.
public sealed interface GcPlan {
    Duration TICKET_LIFE = Duration.ofDays(7);

    static List<GcTarget> plan(Instant now, Duration keep, List<GcTicket> tickets) {
        return Stream.concat(tickets.stream().flatMap(ticket -> own(now, keep, ticket)),
                             bundles(now, tickets))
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

    private static Stream<GcTarget> bundles(Instant now, List<GcTicket> tickets) {
        return tickets.stream()
                      .filter(ticket -> ticket.bundle()
                                              .isPresent())
                      .collect(Collectors.groupingBy(ticket -> ticket.bundle()
                                                                     .or(""),
                                                     TreeMap::new,
                                                     Collectors.toList()))
                      .entrySet()
                      .stream()
                      .flatMap(naming -> bundle(now,
                                                naming.getKey(),
                                                naming.getValue()));
    }

    private static Stream<GcTarget> bundle(Instant now, String name, List<GcTicket> naming) {
        var settled = naming.stream().map(GcPlan::settledAt).toList();

        return settled.stream()
                      .allMatch(Option::isPresent)
               ? due(now,
                     settled.stream()
                            .map(at -> at.or(Instant.MIN))
                            .max(Comparator.naturalOrder())
                            .orElse(Instant.MAX)
                            .plus(TICKET_LIFE),
                     new GcTarget.Bundle(name))
               : Stream.empty();
    }

    /// When the ticket was sealed, once it is also acknowledged; none while either is unknown.
    private static Option<Instant> settledAt(GcTicket ticket) {
        return ticket.acknowledgedAt()
                     .flatMap(_ -> ticket.sealedAt());
    }

    private static Stream<GcTarget> due(Instant now, Instant at, GcTarget target) {
        return now.isBefore(at)
               ? Stream.empty()
               : Stream.of(target);
    }

    record unused() implements GcPlan {}
}
