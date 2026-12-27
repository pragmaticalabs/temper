package org.pragmatica.temper.v2.temperd.agents;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.record.ArchiveRef;
import org.pragmatica.temper.v2.temperd.rows.Sha256;
import org.pragmatica.temper.v2.temperd.rows.VerifiedRecord;


/// What the log route reads of a stored record and archive (delta-log-laneclose 1.3), through the one parser ingest checked it with ([Tar]): the
/// SHA-256 to compare with the record's `archive.sha256`, and the `log` member. The two stay apart because the route answers them apart
/// (`archive-corrupt` against `record-chain-broken`). The ingest checks are reused, so what ingest refused to store the route refuses to serve:
/// not a tar, no `log`, a `log` over 2 MiB.
public sealed interface ArchiveLog {
    /// The query of the stored record with both hashes that cover it, the one [RecordRead] reads with.
    String CHAIN_SQL = RecordRead.SELECT;
    Cause REPORTS_MISSING = Causes.cause("The archive has no " + ArchiveRef.REPORTS + " member");

    /// A row of [#CHAIN_SQL] as a [VerifiedRecord]: the hash recompute of Invariant R, the same one the record GET goes through.
    static Result<VerifiedRecord> chain(RowAccessor row) {
        return RecordRead.chain(row);
    }

    /// The SHA-256 of `bytes` as lower-case hex.
    static Result<String> digest(byte[] bytes) {
        return Sha256.hex(bytes);
    }

    /// The `log` member of `archive`, failing with the ingest check that would have refused the archive.
    static Result<byte[]> member(byte[] archive) {
        return Tar.parsed(archive)
                  .mapError(_ -> IngestChecks.ARCHIVE_NOT_TAR)
                  .flatMap(ArchiveLog::bounded);
    }

    /// The `reports.xml` member of `archive` (#583). Every seal writes one, an empty one when the run left no report, so an archive without it was not made by a seal.
    static Result<byte[]> reports(byte[] archive) {
        return Tar.parsed(archive)
                  .mapError(_ -> IngestChecks.ARCHIVE_NOT_TAR)
                  .flatMap(tar -> Option.option(tar.members().get(ArchiveRef.REPORTS)).toResult(REPORTS_MISSING));
    }

    private static Result<byte[]> bounded(Tar tar) {
        return IngestChecks.logBound(tar).map(_ -> tar.members()
                                                      .get(IngestChecks.LOG));
    }

    record unused() implements ArchiveLog {}
}
