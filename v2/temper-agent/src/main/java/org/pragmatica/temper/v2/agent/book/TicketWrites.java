package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The text-level write seam under the job book (WP12a): a ticket directory's `accept.json` and `grant.json` and nothing else. `revoked[]` of an
/// answer deletes it (IB1 step 4), so that a revoked job is not in the book after an agent restart and is not adopted, listed
/// under `accepted[]` or started again (IB2: `accept.json` only, stated neither or none yet, is kept). WP8's job book owns the
/// other writes (`accept.json`, `grant.json`, the seal) and widens this seam when it merges.
public interface TicketWrites {
    /// Deletes `accept.json` of the ticket. Idempotent: a file that is already gone is a success (the next answer may state
    /// the id again); a file that cannot be deleted is a failure, never a quiet success.
    Result<Unit> deleteAccept(TicketId id);
    /// Deletes `grant.json` of the ticket, with the same idempotence: a job that is revoked while it runs loses its grant once its
    /// unit is stopped.
    Result<Unit> deleteGrant(TicketId id);
}
