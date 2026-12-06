package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.BookEntry;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.JobBook;
import org.pragmatica.temper.v2.agent.book.Revocation;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// On adopting epoch `E` (design 3.2): every ticket of the book that runs under an older epoch is revoked as `Revocation` revokes one
/// (its unit stopped through the identity check, its grant and its `accept.json` dropped), so no job of an epoch the controller no
/// longer states is left running. Every revoke is attempted whatever an earlier one did and any failure fails the discard, so the epoch
/// stays unowned and the next answer adopts it again (`PollLoop.adopt`: discard first, then own). MARKED GUESS: a ticket with an
/// `accept.json` and no `grant.json` is kept, as `Revocation` and the protocol (`revoked[]`, the offer stated again) resolve it; it has
/// no epoch to compare and no unit to leave behind. A sealed ticket is not in the book and stays.
public record EpochDiscard(TicketStore tickets, TicketFiles files, Revocation revocation) {
    /// The one field of `grant.json` this discard reads; every other field is ignored.
    public record GrantEpoch(long epoch) {
        public static GrantEpoch grantEpoch(long epoch) {
            return new GrantEpoch(epoch);
        }
    }

    public EpochDiscard(TicketStore tickets, TicketFiles files, Revocation revocation) {
        this.tickets = tickets;
        this.files = files;
        this.revocation = revocation;
        Components.nonNull(this);
    }

    public static EpochDiscard epochDiscard(TicketStore tickets, TicketFiles files, Revocation revocation) {
        return new EpochDiscard(tickets, files, revocation);
    }

    public Result<Unit> olderThan(long epoch) {
        return JobBook.jobBook(tickets).flatMap(book -> discarded(book, epoch));
    }

    private Result<Unit> discarded(JobBook book, long epoch) {
        return Result.allOf(book.entries()
                                .stream()
                                .filter(BookEntry::running)
                                .map(entry -> unlessCurrent(entry.id(),
                                                            epoch))
                                .toList()).mapToUnit();
    }

    private Result<Unit> unlessCurrent(TicketId id, long epoch) {
        return files.find(id, BookPaths.GRANT)
                    .flatMap(found -> found.map(text -> BookStores.GRANT_MAPPER.readString(text, GrantEpoch.class))
                                           .or(() -> success(GrantEpoch.grantEpoch(epoch))))
                    .flatMap(held -> held.epoch() < epoch
                                     ? revocation.revoke(id)
                                     : success(unit()));
    }
}
