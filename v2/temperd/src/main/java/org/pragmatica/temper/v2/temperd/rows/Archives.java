package org.pragmatica.temper.v2.temperd.rows;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Unit;


/// The archives, and the ONLY code that holds SQL over `archives` (Invariant W; an arch test enforces that). One row per ingested
/// ticket, keyed by the ticket id: an uncompressed tar of `log` and the report XML (C-LOGLANE v4 1.1). The row is inserted by the one
/// ingest transaction, which runs once per id, so an archive is never re-inserted and nothing revives; retention nulls the row's `tar`
/// and sets `expired_at`, and the row stays.
public sealed interface Archives {
    String INSERT = "INSERT INTO archives(id, tar) VALUES (?, ?)";
    String EXPIRE = "UPDATE archives SET tar = NULL, expired_at = now() WHERE id = ? AND tar IS NOT NULL";

    /// The archive `tar` of ticket `id`, written in the caller's ingest transaction.
    static Promise<Integer> insert(SqlConnector tx, String id, byte[] tar) {
        return tx.update(INSERT, id, tar);
    }

    /// Retention of one archive: its `tar` is nulled and `expired_at` set; the count of rows changed, 0 when it was already expired or
    /// absent. MARKED GUESS: which ids to expire (the cutoff) is the retention hook's, not this lane's.
    static Promise<Unit> expire(SqlConnector connector, String id) {
        return connector.update(EXPIRE, id)
                        .map(_ -> Unit.unit());
    }

    record unused() implements Archives {}
}
