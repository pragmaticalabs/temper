package org.pragmatica.temper.v2.temperd.rows;

import java.time.Instant;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Unit;


/// The blob store on the `blobs` table, and the ONLY code that holds SQL over it (an arch test enforces that). A blob is a source bundle,
/// named by the SHA-256 of its bytes, so the same bytes twice are one row; retention deletes a bundle not referenced since a cutoff
/// (D:1498). Archives are not blobs: they are rows of `archives` ([Archives], C-LOGLANE v4 F8).
public sealed interface Blobs {
    String INSERT = "INSERT INTO blobs(sha256, content, size, last_ref_at) VALUES (?, ?, ?, now())"
                  + " ON CONFLICT (sha256) DO UPDATE SET last_ref_at = now()";

    String SELECT = "SELECT content FROM blobs WHERE sha256 = ?";
    String TOUCH = "UPDATE blobs SET last_ref_at = now() WHERE sha256 = ?";
    /// Retention (D:1498, T5): a bundle not referenced since `cutoff` is deleted.
    String DELETE_BUNDLES = "DELETE FROM blobs WHERE last_ref_at < ?";

    /// The bundle bytes under `sha256`, none when there is no such row.
    static Promise<Option<byte[]>> read(SqlConnector connector, String sha256) {
        return connector.queryOptional(SELECT, row -> row.getBytes("content"), sha256);
    }

    /// The submit refreshes the bundle's `last_ref_at`: the count of rows touched, 0 when there is no such bundle.
    static Promise<Integer> touch(SqlConnector tx, String sha256) {
        return tx.update(TOUCH, sha256);
    }

    /// Retention: expired bundles are deleted. MARKED GUESS: `cutoff` is the caller's; the hourly poll hook that calls it (D:1498, T1)
    /// is not this lane's.
    static Promise<Unit> expire(SqlConnector connector, Instant cutoff) {
        return connector.update(DELETE_BUNDLES, cutoff)
                        .map(_ -> Unit.unit());
    }

    /// The bundle `content` under `sha256` (its SHA-256): a new row, or the existing one with its `last_ref_at` refreshed.
    static Promise<Integer> insertBundle(SqlConnector connector, String sha256, byte[] content) {
        return connector.update(INSERT, sha256, content, (long) content.length);
    }

    record unused() implements Blobs {}
}
