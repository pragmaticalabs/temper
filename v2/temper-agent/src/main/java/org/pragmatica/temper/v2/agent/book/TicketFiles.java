package org.pragmatica.temper.v2.agent.book;

import java.time.Instant;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The text-level seam under the job book: the agent's ticket directories and the files in them (`BookPaths` names the files;
/// `BookStores` reads their JSON into a `TicketStore`). Every read ends
/// as exactly one of read (`some`), proven absent (`none`) or unreadable (a failure): a directory that cannot be seen is never
/// an empty book (C-S2-HOSTREAD). Production reads under `~/.temper/tickets` (adapter after the WP1 fix); a unit test supplies
/// an in-memory fake.
public interface TicketFiles {
    /// The ids of the ticket directories; a directory whose name is not a ticket id is a failure.
    Result<List<TicketId>> tickets();
    /// The text of one file of one ticket, or `none` when the file is proven absent.
    Result<Option<String>> find(TicketId id, String file);

    /// A poll begins: the listing of the directories is read again, once, and every read of the poll shares it; a ticket not yet known to be settled is read once to find out (`settled`). A host with no memory has nothing to do.
    default Result<Unit> refresh() {
        return Result.success(Unit.unit());
    }

    /// Whether the host has proven that nothing in this ticket is left for the agent to do, so a scan of the book skips it (#258): its record is durable, stored by the controller (`uploaded`) and its archive is still
    /// there (only the ack is to come), or it is cleaned (none of the ack's files is there; only the collector is to come). It holds until the ticket's directory changes in any way; the by-id reads always reach it.
    default boolean settled(TicketId id) {
        return false;
    }

    /// The sha-256 of a settled ticket's `record.json`; `none` for a ticket cleaned or not settled.
    default Option<String> settledHash(TicketId id) {
        return Option.none();
    }

    /// When a settled, cleaned ticket was acknowledged (its directory's time); `none` for a ticket stored and not acknowledged, or not settled.
    default Option<Instant> acknowledgedAt(TicketId id) {
        return Option.none();
    }

    /// When a settled ticket stored and not acknowledged was born (`accept.json`'s modification time, its directory's where there is none), read once when it was classified; `none` for any other ticket (#258 C-V2-GC-LIMITS).
    default Option<Instant> born(TicketId id) {
        return Option.none();
    }

    /// Records that `id` is settled, as it was read now: `hash` is its record's sha-256, or `none` for a cleaned ticket; `born` is `accept.json`'s modification time, read once with the classification (`none` where the ticket has no
    /// `accept.json` or is cleaned: the directory's time then stands for it).
    default Unit settle(TicketId id, Option<String> hash, Option<Instant> born) {
        return Unit.unit();
    }

    /// A ticket directory this agent has just created, which the listing of this poll does not hold.
    default Unit created(TicketId id) {
        return Unit.unit();
    }
}
