package org.pragmatica.temper.v2.protocol.record;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The record's pointer to its archive (delta-log-laneclose §1.1): the SHA-256 (lower-case hex) of the uncompressed tar the agent built
/// and its size in bytes. It is a field of `record.json`, so it is covered by the record's own hash H; the ingest checks the archive it
/// receives against it. `cuts` names what the seal cut from a member to keep the archive within its bound (C-V233-R1): the member and
/// the bytes taken off it; absent when nothing was cut, so a record of an uncut archive is the bytes it was before the field.
public record ArchiveRef(String sha256, long size, Option<List<Cut>> cuts) {
    /// The archive's member of the run's test reports, the one a bound can cut.
    public static final String REPORTS = "reports.xml";
    private static final int HEX_LENGTH = 64;

    /// One cut: the archive member it was made on and how many bytes of that member were left out. The record names no end: a log member
    /// (`log`) is cut from its front and keeps its last bytes, a structured member (`reports.xml`) is cut from its back and keeps its first.
    public record Cut(String member, long bytes) {
        public Cut(String member, long bytes) {
            this.member = member;
            this.bytes = bytes;
            Components.nonNull(this);
        }

        public static Cut cut(String member, long bytes) {
            return new Cut(member, bytes);
        }
    }

    public ArchiveRef(String sha256, long size, Option<List<Cut>> cuts) {
        cuts = cuts.map(List::copyOf);
        this.sha256 = sha256;
        this.size = size;
        this.cuts = cuts;
        Components.nonNull(this);
    }

    public static Result<ArchiveRef> archiveRef(String sha256, long size) {
        return archiveRef(sha256, size, List.of());
    }

    /// The pointer with the cuts the seal made, in the order made; no cut is the pointer without the field.
    public static Result<ArchiveRef> archiveRef(String sha256, long size, List<Cut> cuts) {
        return Verify.ensure(sha256,
                             Verify.Is::notNull,
                             Causes.cause("An archive reference needs a sha256 of 64 lower-case hex digits and a size of 0 or more"))
                     .filter(Causes.cause("An archive reference needs a sha256 of 64 lower-case hex digits and a size of 0 or more"),
                             text -> text.matches("[0-9a-f]{" + HEX_LENGTH + "}") && size >= 0)
                     .map(text -> new ArchiveRef(text,
                                                 size,
                                                 cuts.isEmpty()
                                                 ? Option.none()
                                                 : Option.some(List.copyOf(cuts))));
    }
}
