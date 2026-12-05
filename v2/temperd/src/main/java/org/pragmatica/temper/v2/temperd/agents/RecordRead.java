package org.pragmatica.temper.v2.temperd.agents;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.temperd.agents.Agents.RecordFetch;
import org.pragmatica.temper.v2.temperd.agents.Agents.RecordServed;
import org.pragmatica.temper.v2.temperd.rows.VerifiedRecord;


/// RP-B 14b, Invariant R (delta-log-laneclose 1.2): the stored record as it was stored, read as a [VerifiedRecord]: `records.raw` verified
/// against `records.hash` and `tickets.sealed_hash`, then served as the exact text that was hashed, never as the JSONB `body`. A chain
/// that does not verify (a changed `raw`, a changed `sealed_hash`) is a failure of the read (`500`), not a record. The archive is not
/// served here: the log route (WP-LOGLANE) reads it through `Blobs.read`.
sealed interface RecordRead {
    String SELECT = "SELECT r.raw, r.hash, t.sealed_hash FROM records r JOIN tickets t ON t.id = r.id WHERE r.id = ?";

    static Promise<Option<RecordServed>> record(SqlConnector connector, RecordFetch request) {
        return connector.queryOptional(SELECT, RecordRead::served, request.id());
    }

    /// The row of [#SELECT] as a [VerifiedRecord]: the one place that feeds `raw` and both hashes to the verifier.
    static Result<VerifiedRecord> chain(RowAccessor row) {
        return Result.all(row.getBytes("raw"),
                          row.getString("hash"),
                          row.getString("sealed_hash"))
                     .flatMap(VerifiedRecord::from);
    }

    private static Result<RecordServed> served(RowAccessor row) {
        return chain(row).map(verified -> RecordServed.recordServed(verified.hash(), verified.text()));
    }

    record unused() implements RecordRead {}
}
