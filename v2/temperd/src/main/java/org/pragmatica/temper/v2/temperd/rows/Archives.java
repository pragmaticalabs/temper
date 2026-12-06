package org.pragmatica.temper.v2.temperd.rows;

import java.time.Instant;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Unit;


/// The archives, and the ONLY code that holds SQL over `archives` (Invariant W; an arch test enforces that). One row per ingested
/// ticket, keyed by the ticket id: an uncompressed tar of `log` and the report XML (C-LOGLANE v4 1.1). The row is inserted by the one
/// ingest transaction, which runs once per id, so an archive is never re-inserted and nothing revives; retention nulls the row's `tar`
/// and sets `expired_at`, and the row stays.
public sealed interface Archives {
    String INSERT = "INSERT INTO archives(id, tar) VALUES (?, ?)";

    /// The archive has no time of its own (Invariant W fixes its columns): its age is its ticket's `submitted_at`.
    String EXPIRE = "UPDATE archives SET tar = NULL, expired_at = now() WHERE tar IS NOT NULL"
                  + " AND id IN (SELECT id FROM tickets WHERE submitted_at < ?)";

    /// The archive `tar` of ticket `id`, written in the caller's ingest transaction.
    static Promise<Integer> insert(SqlConnector tx, String id, byte[] tar) {
        return tx.update(INSERT, id, tar);
    }

    /// Retention (D:1498, run by `Retention` at the first poll after each hour): the `tar` of every archive whose ticket was submitted
    /// before `cutoff` is nulled and `expired_at` set; the rows stay. An archive that is already expired is not touched again, so its
    /// `expired_at` is the instant of its one expiry. MARKED GUESS: the age is the ticket's `submitted_at`, not the instant of ingest.
    static Promise<Unit> expire(SqlConnector connector, Instant cutoff) {
        return connector.update(EXPIRE, cutoff)
                        .map(_ -> Unit.unit());
    }

    record unused() implements Archives {}
}
