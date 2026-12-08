package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.TicketBytes;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Sealed;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// The poll's `sealed[{id,hash}]` (D1005): every ticket directory whose record is durable (`record.durable`, made only after the file
/// force and the directory sync, C-V211E; a `record.json` alone is not listed), with the sha-256 of `record.json`'s bytes
/// as they are on the disk, read as bytes (`TicketBytes`), never as a text re-encoded: a malformed byte, a BOM or a line ending
/// stays what it is. A ticket without a durable record is not listed; a record that cannot be read, or a marker whose record is
/// missing, fails the list, never goes missing from it (C-S2-HOSTREAD). MARKED GUESS: the hash is
/// lower-case hex without an algorithm prefix; the controller's side (S3) settles it. HANDOFF: `HostPollSource` (WP9) puts this
/// list where it now sends `List.of()` for `sealed`.
public sealed interface SealedHashes {
    static Result<List<Sealed>> sealedHashes(TicketBytes files) {
        return files.tickets()
                    .flatMap(ids -> Result.allOf(ids.stream().map(id -> sealedOf(files, id)).toList()))
                    .map(found -> found.stream()
                                       .flatMap(Option::stream)
                                       .toList());
    }

    /// A settled ticket is listed with the hash it was settled with, and a cleaned one is not listed: neither is read again (#258).
    private static Result<Option<Sealed>> sealedOf(TicketBytes files, TicketId id) {
        return files.settled(id)
               ? success(files.settledHash(id).map(hash -> Sealed.sealed(id, hash)))
               : unsettled(files, id);
    }

    private static Result<Option<Sealed>> unsettled(TicketBytes files, TicketId id) {
        return files.findBytes(id, BookPaths.DURABLE)
                    .flatMap(marker -> marker.isPresent()
                                       ? recorded(files, id)
                                       : success(none()));
    }

    private static Result<Option<Sealed>> recorded(TicketBytes files, TicketId id) {
        return files.findBytes(id, BookPaths.SEALED)
                    .flatMap(bytes -> bytes.map(body -> hashed(id, body))
                                           .or(missing(id)));
    }

    private static Result<Option<Sealed>> missing(TicketId id) {
        return HostError.Unreadable.unreadable(id.value() + "/" + BookPaths.SEALED,
                                               "the durable marker is there and the record is not")
                                   .result();
    }

    private static Result<Option<Sealed>> hashed(TicketId id, byte[] body) {
        return RecordDigest.sha256(body).map(hash -> some(Sealed.sealed(id, hash)));
    }

    record unused() implements SealedHashes {}
}
