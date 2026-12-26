package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.ArchiveRef;


/// What the report verbs read of a served ticket: the `id` it answers for, the asked ticket as `original` when a re-book is served
/// in its place (#538), and the record's pointer to the archive, which names what the seal cut.
public record ServedArchive(String id, Option<String> original, Option<ArchiveRef> archive) {
    public static ServedArchive servedArchive(String id, Option<String> original, Option<ArchiveRef> archive) {
        return new ServedArchive(id, original, archive);
    }
}
