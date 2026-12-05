package org.pragmatica.temper.v2.temperd.rows;

import java.time.Instant;
import java.time.OffsetDateTime;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;


/// The blob store on the `blobs` table, and the ONLY code that holds SQL over it (Invariant W; an arch test enforces that). A blob is
/// named by the SHA-256 of its bytes, so the same bytes twice are one row. A row is a `bundle` (a source tree, deleted by retention) or
/// an `archive` (a sealed record's tar; retention keeps its row as a tombstone: `content` NULL, `deleted_at` set). [#read] is the one
/// reader: a tombstone is `Expired`, "absent, with the reason", never bytes. [#insertArchive] revives a tombstone of the same key.
public sealed interface Blobs {
    String INSERT = "INSERT INTO blobs(sha256, content, size, last_ref_at, kind) VALUES (?, ?, ?, now(), 'bundle')"
                  + " ON CONFLICT (sha256) DO UPDATE SET last_ref_at = now()";

    String INSERT_ARCHIVE = "INSERT INTO blobs(sha256, content, size, last_ref_at, kind) VALUES (?, ?, ?, now(), 'archive')"
                          + " ON CONFLICT (sha256) DO UPDATE SET content = EXCLUDED.content, deleted_at = NULL, last_ref_at = now()"
                          + " WHERE blobs.kind = 'archive'";

    String SELECT = "SELECT kind, content, content IS NOT NULL AS content_set, deleted_at, deleted_at IS NOT NULL AS deleted_set"
                  + " FROM blobs WHERE sha256 = ?";

    String TOUCH = "UPDATE blobs SET last_ref_at = now() WHERE sha256 = ? AND kind = 'bundle'";
    /// Retention (D:1498, T5): a bundle not referenced since `cutoff` is deleted; an archive is only tombstoned.
    String DELETE_BUNDLES = "DELETE FROM blobs WHERE kind = 'bundle' AND last_ref_at < ?";

    String TOMBSTONE_ARCHIVES = "UPDATE blobs SET content = NULL, deleted_at = now() WHERE kind = 'archive' AND content IS NOT NULL"
                              + " AND last_ref_at < ?";

    /// What [#read] finds under a key.
    sealed interface Found {
        /// The bytes of a live row, and its kind.
        record Present(String kind, byte[] bytes) implements Found {
            static Present present(String kind, byte[] bytes) {
                return new Present(kind, bytes);
            }
        }

        /// A tombstone: the archive that was here expired at `deletedAt`.
        record Expired(Instant deletedAt) implements Found {
            static Expired expired(Instant deletedAt) {
                return new Expired(deletedAt);
            }
        }

        /// No row.
        record Absent() implements Found {
            static Absent absent() {
                return new Absent();
            }
        }
    }

    /// The one reader of `blobs`.
    static Promise<Found> read(SqlConnector connector, String sha256) {
        return connector.queryOptional(SELECT, Blobs::found, sha256)
                        .map(found -> found.or(Found.Absent.absent()));
    }

    /// The archive `bytes` under `sha256` (its SHA-256, which the caller has checked): a new row, or the revived tombstone.
    static Promise<Integer> insertArchive(SqlConnector tx, String sha256, byte[] bytes) {
        return tx.update(INSERT_ARCHIVE, sha256, bytes, (long) bytes.length);
    }

    /// The submit refreshes the bundle's `last_ref_at`: the count of rows touched, 0 when there is no such bundle.
    static Promise<Integer> touch(SqlConnector tx, String sha256) {
        return tx.update(TOUCH, sha256);
    }

    /// Retention, in one transaction: expired bundles are deleted, expired archives become tombstones. MARKED GUESS: `cutoff` is the
    /// caller's; the hourly poll hook that calls it (D:1498, T1) is not this lane's.
    static Promise<Unit> expire(SqlConnector connector, Instant cutoff) {
        return connector.transactional(tx -> tx.update(DELETE_BUNDLES, cutoff)
                                               .flatMap(_ -> tx.update(TOMBSTONE_ARCHIVES, cutoff))
                                               .map(_ -> Unit.unit()));
    }

    private static Result<Found> found(RowAccessor row) {
        return row.getBoolean("deleted_set")
                  .flatMap(deleted -> deleted
                                      ? row.getObject("deleted_at", OffsetDateTime.class)
                                           .map(OffsetDateTime::toInstant)
                                           .map(Found.Expired::expired)
                                      : live(row));
    }

    private static Result<Found> live(RowAccessor row) {
        return Result.all(row.getString("kind"),
                          row.getBytes("content"))
                     .map(Found.Present::present);
    }

    /// The bundle `content` under `sha256` (its SHA-256): a new row, or the existing one with its `last_ref_at` refreshed.
    static Promise<Integer> insertBundle(SqlConnector connector, String sha256, byte[] content) {
        return connector.update(INSERT, sha256, content, (long) content.length);
    }

    record unused() implements Blobs {}
}
