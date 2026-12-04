package org.pragmatica.temper.v2.agent.adapter;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Sealed;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// The poll's `sealed[{id,hash}]` (D1005): every ticket directory that holds a `record.json`, with the sha-256 of that file's bytes
/// as they are on the disk (the file is UTF-8 text, so its text re-encodes to the same bytes). A ticket without a record is not
/// listed; a record that cannot be read fails the list, never goes missing from it (C-S2-HOSTREAD). MARKED GUESS: the hash is
/// lower-case hex without an algorithm prefix; the controller's side (S3) settles it. HANDOFF: `HostPollSource` (WP9) puts this
/// list where it now sends `List.of()` for `sealed`.
public sealed interface SealedHashes {
    static Result<List<Sealed>> sealedHashes(TicketFiles files) {
        return files.tickets()
                    .flatMap(ids -> Result.allOf(ids.stream().map(id -> sealedOf(files, id)).toList()))
                    .map(found -> found.stream()
                                       .flatMap(Option::stream)
                                       .toList());
    }

    private static Result<Option<Sealed>> sealedOf(TicketFiles files, TicketId id) {
        return files.find(id, BookPaths.SEALED)
                    .flatMap(text -> text.map(body -> hashed(id, body))
                                         .or(success(none())));
    }

    private static Result<Option<Sealed>> hashed(TicketId id, String body) {
        return RecordDigest.sha256(body.getBytes(StandardCharsets.UTF_8)).map(hash -> some(Sealed.sealed(id, hash)));
    }

    record unused() implements SealedHashes {}
}
