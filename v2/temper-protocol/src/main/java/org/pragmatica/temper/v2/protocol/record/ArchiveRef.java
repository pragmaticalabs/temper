package org.pragmatica.temper.v2.protocol.record;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The record's pointer to its archive (delta-log-laneclose §1.1): the SHA-256 (lower-case hex) of the uncompressed tar the agent built
/// and its size in bytes. It is a field of `record.json`, so it is covered by the record's own hash H; the ingest checks the archive it
/// receives against it.
public record ArchiveRef(String sha256, long size) {
    private static final int HEX_LENGTH = 64;

    public ArchiveRef(String sha256, long size) {
        this.sha256 = sha256;
        this.size = size;
        Components.nonNull(this);
    }

    public static Result<ArchiveRef> archiveRef(String sha256, long size) {
        return Verify.ensure(sha256,
                             Verify.Is::notNull,
                             Causes.cause("An archive reference needs a sha256 of 64 lower-case hex digits and a size of 0 or more"))
                     .filter(Causes.cause("An archive reference needs a sha256 of 64 lower-case hex digits and a size of 0 or more"),
                             text -> text.matches("[0-9a-f]{" + HEX_LENGTH + "}") && size >= 0)
                     .map(text -> new ArchiveRef(text, size));
    }
}
