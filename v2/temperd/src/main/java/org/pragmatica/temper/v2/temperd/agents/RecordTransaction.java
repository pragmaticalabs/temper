package org.pragmatica.temper.v2.temperd.agents;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.controller.Archive;
import org.pragmatica.temper.v2.controller.ControllerError.ArchiveTooLarge;
import org.pragmatica.temper.v2.controller.ControllerError.TicketAlreadySealed;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.HostState;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.controller.Upload;
import org.pragmatica.temper.v2.controller.Upload.Repeat;
import org.pragmatica.temper.v2.controller.Upload.Stored;
import org.pragmatica.temper.v2.protocol.record.ConflictReason;
import org.pragmatica.temper.v2.protocol.record.RecordBound;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.agents.Agents.RecordReply;
import org.pragmatica.temper.v2.temperd.agents.Agents.RecordRequest;
import org.pragmatica.temper.v2.temperd.agents.Agents.UploadBody;
import org.pragmatica.temper.v2.temperd.agents.IngestChecks.Candidate;
import org.pragmatica.temper.v2.temperd.rows.Archives;
import org.pragmatica.temper.v2.temperd.rows.BookingModes;
import org.pragmatica.temper.v2.temperd.rows.HostRows;
import org.pragmatica.temper.v2.temperd.rows.Sha256;
import org.pragmatica.temper.v2.temperd.rows.TicketRows;


/// One `PUT /agent/v1/records/{id}` in ONE transaction, in the lock order the poll keeps: the host row `FOR UPDATE`, then the
/// ticket row `FOR UPDATE`. A retired host is answered `410` before the ticket is read; the lease check IB4 (epoch, first hash,
/// second hash) is `Ticket.uploaded` of the core, and this class only reads the rows, calls it and writes: the ticket row turns
/// `INGESTED` and the `records` row is inserted, together or not at all. A repeat of the stored hash writes nothing. The time of the
/// upload is taken after both locks are held (a wait for them must not leave the lease check on an older clock).
/// C-S3-ARCHIVE: the body also carries the bounded archive ([Agents.UploadBody]); the core's [Archive] enforces the bounds, an upload
/// over either is `413` and, the bounds being checked with the body parsed and before any row is read, nothing is stored. The archive
/// row is inserted with the records row, in the same transaction.
/// RP-B: the lease check passed, the upload is stored only when its hash is the one the agent stated (`guarded`); the exact bytes
/// that hash covers are kept as `records.raw`, the only copy of the record, and the read route serves them.
/// RP-B (lead ruling): the record arrives as opaque bytes (`record_b64`); the hash is the SHA-256 of the decoded bytes, they are stored
/// verbatim, and they are parsed only to validate and to read the lease fields. MARKED GUESSES: the archive is not in the hash (a retry
/// of the same record with a longer log tail is a repeat, not a conflict), and the host named by the record must be the host of the
/// key (a record of another host is a `400`, not a lease question).
sealed interface RecordTransaction {
    String INSERT = "INSERT INTO records(id, hash, raw) VALUES (?, ?, ?)";
    Cause NOT_THIS_UPLOAD = Causes.cause("The record names another ticket or another host than the upload does");

    /// The upload as read: who, which ticket, the record (`content`) and the hash of its bytes.
    record Parsed(HostName host,
                  TicketId id,
                  TicketRecord content,
                  String hash,
                  String body,
                  byte[] raw,
                  Option<byte[]> archive) {
        static Parsed parsed(HostName host,
                             TicketId id,
                             TicketRecord content,
                             String hash,
                             String body,
                             byte[] raw,
                             Option<byte[]> archive) {
            return new Parsed(host, id, content, hash, body, raw, archive);
        }

        /// The record read beside its row (#563): a cancel the row holds counts for the verdict and for the re-book, also when the agent sealed before it heard of it.
        Parsed beside(Ticket ticket) {
            return new Parsed(host,
                              id,
                              content.cancelledWhen(ticket.cancelRequested()),
                              hash,
                              body,
                              raw,
                              archive);
        }

        Result<Parsed> agreed() {
            return content.id()
                          .equals(id) && content.host()
                                                .equals(host.text())
                   ? Result.success(this)
                   : NOT_THIS_UPLOAD.result();
        }
    }

    static Promise<RecordReply> upload(SqlConnector connector, RecordRequest request) {
        return parsed(request).fold(cause -> Promise.success(refused(cause)),
                                    parsed -> connector.transactional(tx -> hostRow(tx, parsed))
                                                       .flatMap(reply -> judged(connector, reply)));
    }

    /// #576: the run just ingested may be the one that switches the learned booking off; the reply stands either way.
    private static Promise<RecordReply> judged(SqlConnector connector, RecordReply reply) {
        return BookingModes.judged(connector,
                                   Instant.now())
                           .map(_ -> reply);
    }

    private static RecordReply refused(Cause cause) {
        return cause instanceof ArchiveTooLarge
               ? RecordReply.tooLarge(cause.message())
               : RecordReply.badRequest(cause.message());
    }

    /// The size bound (C-RPAB-BOUND) is read in two steps, each alone: the encoded body is capped first, by `RecordBound.encodedLimit()`
    /// (computed from the one bound), before it is parsed or decoded; then the record and the archive, as decoded, are counted against
    /// `RecordBound.STORED_LIMIT` through the core's [Archive], before any row is read. `Result.all` would wrap a refusal in a composite
    /// cause, which the reply mapping would read as a `400` instead of the `413` (C-S3-ARCHIVE), so each refusal is returned on its own.
    /// The `log` bound is an ingest check ([IngestChecks]), a `409`.
    private static Result<Parsed> parsed(RecordRequest request) {
        return encodedWithinCap(request).flatMap(body -> Wire.MAPPER.readString(body, UploadBody.class))
                               .flatMap(upload -> decoded(request, upload));
    }

    private static Result<String> encodedWithinCap(RecordRequest request) {
        return Verify.ensure((long) request.body().getBytes(StandardCharsets.UTF_8).length,
                             Verify.Is::lessThanOrEqualTo,
                             RecordBound.encodedLimit(),
                             bytes -> ArchiveTooLarge.archiveTooLarge("encoded body",
                                                                      bytes,
                                                                      RecordBound.encodedLimit()))
                     .map(_ -> request.body());
    }

    private static Result<Parsed> decoded(RecordRequest request, UploadBody upload) {
        return Result.all(Result.lift(Causes::fromThrowable,
                                      () -> Base64.getDecoder().decode(upload.recordB64())),
                          Result.lift(Causes::fromThrowable,
                                      () -> upload.archiveB64()
                                                  .map(text -> Base64.getDecoder().decode(text))))
                     .flatMap((raw, archive) -> stored(raw, archive).flatMap(_ -> parsed(request, raw, archive)));
    }

    /// The record and the archive together, as they would be stored, within `RecordBound.STORED_LIMIT`.
    private static Result<Archive> stored(byte[] raw, Option<byte[]> archive) {
        return Archive.archive(raw.length + archive.map(bytes -> bytes.length).or(0),
                               "",
                               "");
    }

    /// The hash is over the decoded bytes as they came; they are parsed to validate and to read the lease fields, never re-encoded.
    private static Result<Parsed> parsed(RecordRequest request, byte[] raw, Option<byte[]> archive) {
        var text = new String(raw, StandardCharsets.UTF_8);

        return Result.all(HostName.hostName(request.host()),
                          TicketId.ticketId(request.id()),
                          Sha256.hex(raw),
                          Wire.MAPPER.readString(text, TicketRecord.class))
                     .map((host, id, hash, content) -> Parsed.parsed(host, id, content, hash, text, raw, archive))
                     .flatMap(Parsed::agreed);
    }

    private static Promise<RecordReply> hostRow(SqlConnector tx, Parsed parsed) {
        return tx.queryOptional(HostRows.SELECT + " WHERE name = ? FOR UPDATE",
                                HostRows::stored,
                                parsed.host().text())
                 .flatMap(row -> retired(row)
                                 ? Promise.success(RecordReply.gone())
                                 : ticketRow(tx, parsed));
    }

    private static boolean retired(Option<HostRows.Stored> row) {
        return row.map(hostRows -> hostRows.host()
                                           .state() == HostState.RETIRED)
                  .or(false);
    }

    private static Promise<RecordReply> ticketRow(SqlConnector tx, Parsed parsed) {
        return tx.queryOptional(TicketRows.SELECT_ROWS + " WHERE t.id = ? FOR UPDATE",
                                TicketRows::ticket,
                                parsed.id().value())
                 .flatMap(row -> row.fold(() -> Promise.success(RecordReply.notFound("No such ticket: " + parsed.id()
                                                                                                                .value())),
                                          ticket -> uploaded(tx,
                                                             parsed.beside(ticket),
                                                             ticket)));
    }

    private static Promise<RecordReply> uploaded(SqlConnector tx, Parsed parsed, Ticket ticket) {
        return UtcInstant.utcInstant(Instant.now())
                         .async()
                         .flatMap(at -> decided(tx, parsed, ticket, at));
    }

    private static Promise<RecordReply> decided(SqlConnector tx, Parsed parsed, Ticket ticket, UtcInstant at) {
        return ticket.uploaded(parsed.host(),
                               parsed.content().epoch(),
                               parsed.hash(),
                               VerdictRules.sealed(parsed.content()),
                               at)
                     .fold(cause -> Promise.success(conflicted(cause)),
                           upload -> accepted(tx, parsed, upload));
    }

    /// A ticket that is already sealed never takes a record (#453): the reply names it, so the agent stops sending.
    private static RecordReply conflicted(Cause cause) {
        return cause instanceof TicketAlreadySealed
               ? RecordReply.conflict(ConflictReason.TICKET_SEALED)
               : RecordReply.conflict(cause.message());
    }

    private static Promise<RecordReply> accepted(SqlConnector tx, Parsed parsed, Upload upload) {
        return switch (upload) {
            case Stored stored -> guarded(tx, parsed, stored);
            case Repeat _ -> Promise.success(RecordReply.repeated(parsed.hash()));
        };
    }

    /// RP-B, the LEVEL A invariant and the one ingest (delta-log-laneclose 1.1): the record is stored only when `tickets.sealed_hash` (H,
    /// written by the poll) is set and the four checks pass ([IngestChecks]: sha256(raw) = H; sha256(archive) = `archive.sha256`; the
    /// archive parses as an uncompressed tar; `log` is there and at most 2 MiB). Otherwise nothing is stored (no `records`, no blob, the
    /// ticket stays `RUNNING`, so no ack), the refusal is written for the alarm `upload-refused(<id>)`, and the answer is `409` (IB4:
    /// the agent keeps its buffer). A ticket with no H is refused the same way.
    private static Promise<RecordReply> guarded(SqlConnector tx, Parsed parsed, Stored stored) {
        return Sealing.statement(tx,
                                 parsed.id())
                      .flatMap(sealed -> checked(parsed, sealed).fold(cause -> refused(tx, parsed, cause),
                                                                      archive -> store(tx, parsed, stored, archive)));
    }

    private static Result<Candidate> checked(Parsed parsed, Option<String> sealed) {
        return IngestChecks.statedHash(parsed.hash(),
                                       sealed)
                           .flatMap(_ -> IngestChecks.archive(parsed.body(),
                                                              parsed.archive()));
    }

    private static Promise<RecordReply> refused(SqlConnector tx, Parsed parsed, Cause cause) {
        return Sealing.refused(tx,
                               parsed.host(),
                               parsed.content().epoch(),
                               parsed.id(),
                               parsed.hash(),
                               cause.message())
                      .map(_ -> refusedReply(cause));
    }

    /// The refusal's own text, but for the one that heals at the next poll (#453): the poll has not stated the record's hash yet.
    private static RecordReply refusedReply(Cause cause) {
        return cause.equals(IngestChecks.NOT_STATED)
               ? RecordReply.conflict(ConflictReason.NOT_STATED)
               : RecordReply.conflict(cause.message());
    }

    /// The ticket row turns `INGESTED`, the `records` row (raw bytes, hash) and the `archives` row are written, in the one
    /// transaction of the upload: a failure of any of them rolls all back.
    private static Promise<RecordReply> store(SqlConnector tx, Parsed parsed, Stored stored, Candidate archive) {
        return TicketRows.updates(List.of(stored.ticket()))
                         .async()
                         .flatMap(rows -> tx.batch(TicketRows.UPDATE, rows))
                         .flatMap(_ -> tx.update(INSERT,
                                                 parsed.id().value(),
                                                 parsed.hash(),
                                                 parsed.raw()))
                         .flatMap(_ -> Archives.insert(tx,
                                                       parsed.id().value(),
                                                       archive.bytes()))
                         .flatMap(_ -> UtcInstant.utcInstant(Instant.now()).async())
                         .flatMap(now -> RunEvidence.written(tx,
                                                             stored.ticket(),
                                                             parsed.content(),
                                                             now)
                                                    .flatMap(_ -> Rebookings.afterRecord(tx,
                                                                                         stored.ticket(),
                                                                                         parsed.content(),
                                                                                         parsed.host(),
                                                                                         now)))
                         .map(_ -> RecordReply.stored(parsed.hash()));
    }

    record unused() implements RecordTransaction {}
}
