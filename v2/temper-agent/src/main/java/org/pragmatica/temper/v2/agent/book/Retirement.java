package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.check.Components;


/// WP12b (design 3.2, `410`): a host whose epoch is retired stops the units it started. The units are the book's running
/// tickets (a `grant.json`, not sealed); a ticket with an `accept.json` only has no unit. Every stop is attempted, whatever an
/// earlier one did, and any failure fails the retirement, so the poll ends with the epoch still owned and the next `410`
/// states it again. Discarding the directories, `H=0` and the local alarm are not here.
public record Retirement(TicketStore tickets, UnitStop stop) {
    public Retirement(TicketStore tickets, UnitStop stop) {
        this.tickets = tickets;
        this.stop = stop;
        Components.nonNull(this);
    }

    public static Retirement retirement(TicketStore tickets, UnitStop stop) {
        return new Retirement(tickets, stop);
    }

    /// Stops every running unit of the book; the book that cannot be read fails (the units cannot be named).
    public Result<Unit> retire() {
        return JobBook.jobBook(tickets).flatMap(this::stopAll);
    }

    private Result<Unit> stopAll(JobBook book) {
        return Result.allOf(book.entries()
                                .stream()
                                .filter(BookEntry::running)
                                .map(entry -> stop.stop(entry.id()))
                                .toList()).mapToUnit();
    }
}
