package org.pragmatica.temper.v2.temperd.rows;

import java.time.Instant;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Unit;


/// STUB for the red run of C-LOGLANE RP-B (replaced by the real accessor in the next commit): it holds the API the tests compile
/// against and the behaviour of the code before the change (no tombstone, no read of a blob).
public sealed interface Blobs {
    /// What [#read] finds under a key.
    sealed interface Found {
        /// The bytes of a live row, and its kind.
        record Present(String kind, byte[] bytes) implements Found {}

        /// A tombstone: the archive that was here expired at `deletedAt`.
        record Expired(Instant deletedAt) implements Found {}

        /// No row.
        record Absent() implements Found {}
    }

    static Promise<Found> read(SqlConnector connector, String sha256) {
        return Promise.success(new Found.Absent());
    }

    static Promise<Integer> insertArchive(SqlConnector tx, String sha256, byte[] bytes) {
        return Promise.success(0);
    }

    static Promise<Unit> expire(SqlConnector connector, Instant cutoff) {
        return Promise.success(Unit.unit());
    }

    record unused() implements Blobs {}
}
