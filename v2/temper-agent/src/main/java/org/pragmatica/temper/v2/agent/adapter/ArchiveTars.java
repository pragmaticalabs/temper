package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.unit.Archive;
import org.pragmatica.temper.v2.protocol.record.ArchiveRef;


/// STUB (red commit): builds nothing yet.
public sealed interface ArchiveTars {
    long LOG_LIMIT = 2L<< 20;

    static Result<Archive> archive(byte[] logTail, byte[] reports) {
        return RecordDigest.sha256(new byte[0])
                           .flatMap(hash -> ArchiveRef.archiveRef(hash, 0))
                           .map(ref -> Archive.archive(new byte[0], ref));
    }

    record unused() implements ArchiveTars {}
}
