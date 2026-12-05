package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.check.Components;


/// WP12b (design 3.2, `410`): a host whose epoch is retired leaves no job in its book. One rule with `revoked[]` (C-V219 N2): every
/// ticket of the book is revoked as `Revocation` revokes one, so a running ticket has its unit stopped and its grant dropped, and every
/// `accept.json` goes, which leaves the book empty for the epoch the next answer adopts (`discardOlderThan` succeeds only on an empty
/// book). Every revoke is attempted, whatever an earlier one did, and any failure fails the retirement, so the poll ends with the epoch
/// still owned and the next `410` states it again. Sealed tickets are not in the book and stay. Discarding the directories, `H=0` and
/// the local alarm are not here.
public record Retirement(TicketStore tickets, Revocation revocation) {
    public Retirement(TicketStore tickets, Revocation revocation) {
        this.tickets = tickets;
        this.revocation = revocation;
        Components.nonNull(this);
    }

    public static Retirement retirement(TicketStore tickets, Revocation revocation) {
        return new Retirement(tickets, revocation);
    }

    /// Revokes every ticket of the book; the book that cannot be read fails (the tickets cannot be named).
    public Result<Unit> retire() {
        return JobBook.jobBook(tickets).flatMap(this::revokeAll);
    }

    private Result<Unit> revokeAll(JobBook book) {
        return Result.allOf(book.entries().stream().map(entry -> revocation.revoke(entry.id())).toList()).mapToUnit();
    }
}
