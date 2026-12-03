package org.pragmatica.temper.v2.controller;

import java.util.Comparator;
import java.util.List;

import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// A1 (L6), the `since=` read of `GET /api/v1/tickets`: every ticket submitted at or after `since`, in every state, sealed and
/// ingested tickets included, oldest first. The state is never a filter here: a list that showed only live tickets would hide
/// exactly the tickets whose verdict and cause a reader asks for.
/// MARKED GUESS: `since` is compared with the ticket's submit time (the design names the parameter, not the column; a running
/// row carries no other instant). The lane, host and state filters of the route are the Tickets slice's query.
public sealed interface TicketListing {
    Comparator<Ticket> ORDER = Comparator.comparing((Ticket ticket) -> ticket.submission()
                                                                             .submittedAt()
                                                                             .value()).thenComparing(ticket -> ticket.id()
                                                                                                                     .text());

    static List<Ticket> since(List<Ticket> rows, UtcInstant since) {
        return rows.stream()
                   .filter(row -> !row.submission()
                                      .submittedAt()
                                      .value()
                                      .isBefore(since.value()))
                   .sorted(ORDER)
                   .toList();
    }

    record unused() implements TicketListing {}
}
