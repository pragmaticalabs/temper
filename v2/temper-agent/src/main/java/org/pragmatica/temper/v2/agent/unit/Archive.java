package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.ArchiveRef;


/// The archive of one ended run (delta-log-laneclose §1.1): the bytes of the uncompressed tar that holds the log tail and the
/// reports, and the pointer to them (`ArchiveRef`: sha256 and size of exactly these bytes) that the record carries.
public record Archive(byte[] tar, ArchiveRef ref) {
    public Archive(byte[] tar, ArchiveRef ref) {
        this.tar = tar;
        this.ref = ref;
        Components.nonNull(this);
    }

    public static Archive archive(byte[] tar, ArchiveRef ref) {
        return new Archive(tar, ref);
    }
}
