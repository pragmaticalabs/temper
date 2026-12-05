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
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.controller.Archive;
import org.pragmatica.temper.v2.controller.ControllerError.ArchiveTooLarge;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.HostState;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.controller.Upload;
import org.pragmatica.temper.v2.controller.Upload.Repeat;
import org.pragmatica.temper.v2.controller.Upload.Stored;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.agents.Agents.ArchiveBody;
import org.pragmatica.temper.v2.temperd.agents.Agents.RecordReply;
import org.pragmatica.temper.v2.temperd.agents.Agents.RecordRequest;
import org.pragmatica.temper.v2.temperd.agents.Agents.UploadBody;
import org.pragmatica.temper.v2.temperd.rows.HostRows;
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
/// that hash covers are kept beside the JSONB body (`records.raw`), and the read route serves them.
/// RP-B (lead ruling): the record arrives as opaque bytes (`record_b64`); the hash is the SHA-256 of the decoded bytes, they are stored
/// verbatim, and they are parsed only to validate and to read the lease fields. MARKED GUESSES: the archive is not in the hash (a retry
/// of the same record with a longer log tail is a repeat, not a conflict), and the host named by the record must be the host of the
/// key (a record of another host is a `400`, not a lease question).
sealed interface RecordTransaction {
    String INSERT = "INSERT INTO records(id, hash, body, raw) VALUES (?, ?, ?::jsonb, ?)";
    String INSERT_ARCHIVE = "INSERT INTO archives(id, log_tail, reports) VALUES (?, ?, ?)";
    Cause NOT_THIS_UPLOAD = Causes.cause("The record names another ticket or another host than the upload does");
    String NOT_STATED = "No sealed statement of this record from this epoch: the record is refused";
    String NOT_THE_SEALED = "The record is not the sealed one: its hash is not the stated hash";

    /// The upload as read: who, which ticket, the record (`content`) and the hash of its bytes.
    record Parsed(HostName host, TicketId id, TicketRecord content, String hash, String body, byte[] raw, Archive archive) {
        static Parsed parsed(HostName host,
                             TicketId id,
                             TicketRecord content,
                             String hash,
                             String body,
                             byte[] raw,
                             Archive archive) {
            return new Parsed(host, id, content, hash, body, raw, archive);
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
                                    parsed -> connector.transactional(tx -> hostRow(tx, parsed)));
    }

    private static RecordReply refused(Cause cause) {
        return cause instanceof ArchiveTooLarge
               ? RecordReply.tooLarge(cause.message())
               : RecordReply.badRequest(cause.message());
    }

    private static Result<Parsed> parsed(RecordRequest request) {
        return Wire.MAPPER.readString(request.body(),
                                      UploadBody.class)
                          .flatMap(upload -> archived(request, upload));
    }

    /// The archive bounds are checked first and alone: `Result.all` would wrap their refusal in a composite cause, which the
    /// reply mapping would read as a `400` instead of the `413` (C-S3-ARCHIVE).
    private static Result<Parsed> archived(RecordRequest request, UploadBody upload) {
        return archive(request, upload).flatMap(archive -> decoded(request, upload, archive));
    }

    private static Result<Parsed> decoded(RecordRequest request, UploadBody upload, Archive archive) {
        return Result.lift(Causes::fromThrowable,
                           () -> Base64.getDecoder().decode(upload.recordB64()))
                     .flatMap(raw -> parsed(request, raw, archive));
    }

    /// The hash is over the decoded bytes as they came; they are parsed to validate and to read the lease fields, never re-encoded.
    private static Result<Parsed> parsed(RecordRequest request, byte[] raw, Archive archive) {
        var text = new String(raw, StandardCharsets.UTF_8);

        return Result.all(HostName.hostName(request.host()),
                          TicketId.ticketId(request.id()),
                          Sha256.hex(raw),
                          Wire.MAPPER.readString(text, TicketRecord.class))
                     .map((host, id, hash, content) -> Parsed.parsed(host,
                                                                     id,
                                                                     content,
                                                                     hash,
                                                                     text,
                                                                     raw,
                                                                     archive))
                     .flatMap(Parsed::agreed);
    }

    private static Result<Archive> archive(RecordRequest request, UploadBody upload) {
        return Archive.archive(request.body().getBytes(StandardCharsets.UTF_8).length,
                               upload.archive().map(ArchiveBody::logTail).or(""),
                               upload.archive().map(ArchiveBody::reports).or(""));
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
                                          ticket -> uploaded(tx, parsed, ticket)));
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
                               at)
                     .fold(cause -> Promise.success(RecordReply.conflict(cause.message())),
                           upload -> accepted(tx, parsed, upload));
    }

    private static Promise<RecordReply> accepted(SqlConnector tx, Parsed parsed, Upload upload) {
        return switch (upload) {
            case Stored stored -> guarded(tx, parsed, stored);
            case Repeat _ -> Promise.success(RecordReply.repeated(parsed.hash()));
        };
    }

    /// RP-B, the LEVEL A invariant: the record is stored only when it hashes to what the agent stated it sealed (`sealed[]` of its poll,
    /// kept by [Sealing]). Otherwise nothing is stored (no `records`, no archive, the ticket stays `RUNNING`, so no ack), the refusal
    /// is written for the alarm `upload-refused(<id>)`, and the answer is `409` (IB4: the agent keeps its buffer). MARKED GUESS: an
    /// upload with no statement is refused the same way.
    private static Promise<RecordReply> guarded(SqlConnector tx, Parsed parsed, Stored stored) {
        return Sealing.statement(tx,
                                 parsed.host(),
                                 parsed.content().epoch(),
                                 parsed.id())
                      .flatMap(statement -> statement.filter(parsed.hash()::equals)
                                                     .isPresent()
                                            ? store(tx, parsed, stored)
                                            : refused(tx, parsed, statement));
    }

    private static Promise<RecordReply> refused(SqlConnector tx, Parsed parsed, Option<String> statement) {
        var reason = statement.fold(() -> NOT_STATED, _ -> NOT_THE_SEALED);

        return Sealing.refused(tx,
                               parsed.host(),
                               parsed.content().epoch(),
                               parsed.id(),
                               parsed.hash(),
                               reason)
                      .map(_ -> RecordReply.conflict(reason));
    }

    private static Promise<RecordReply> store(SqlConnector tx, Parsed parsed, Stored stored) {
        return TicketRows.updates(List.of(stored.ticket()))
                         .async()
                         .flatMap(rows -> tx.batch(TicketRows.UPDATE, rows))
                         .flatMap(_ -> tx.update(INSERT,
                                                 parsed.id().value(),
                                                 parsed.hash(),
                                                 parsed.body(),
                                                 parsed.raw()))
                         .flatMap(_ -> tx.update(INSERT_ARCHIVE,
                                                 parsed.id().value(),
                                                 utf8(parsed.archive().logTail()),
                                                 utf8(parsed.archive().reports())))
                         .map(_ -> RecordReply.stored(parsed.hash()));
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    record unused() implements RecordTransaction {}
}
