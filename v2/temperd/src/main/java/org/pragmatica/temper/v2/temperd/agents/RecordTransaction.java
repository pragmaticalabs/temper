package org.pragmatica.temper.v2.temperd.agents;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.HostState;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.controller.Upload;
import org.pragmatica.temper.v2.controller.Upload.Repeat;
import org.pragmatica.temper.v2.controller.Upload.Stored;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.agents.Agents.RecordReply;
import org.pragmatica.temper.v2.temperd.agents.Agents.RecordRequest;
import org.pragmatica.temper.v2.temperd.rows.HostRows;
import org.pragmatica.temper.v2.temperd.rows.TicketRows;


/// One `PUT /agent/v1/records/{id}` in ONE transaction, in the lock order the poll keeps: the host row `FOR UPDATE`, then the
/// ticket row `FOR UPDATE`. A retired host is answered `410` before the ticket is read; the lease check IB4 (epoch, first hash,
/// second hash) is `Ticket.uploaded` of the core, and this class only reads the rows, calls it and writes: the ticket row turns
/// `INGESTED` and the `records` row is inserted, together or not at all. A repeat of the stored hash writes nothing. The time of the
/// upload is taken after both locks are held (a wait for them must not leave the lease check on an older clock).
/// MARKED GUESSES: the body is the `TicketRecord` JSON alone (the bounded archive of design 5.1 is not carried), its hash is the
/// SHA-256 of the body bytes, the record is stored as the agent sent it, and the host named by the record must be the host of
/// the key (a record of another host is a `400`, not a lease question).
sealed interface RecordTransaction {
    String INSERT = "INSERT INTO records(id, hash, body) VALUES (?, ?, ?::jsonb)";
    Cause NOT_THIS_UPLOAD = Causes.cause("The record names another ticket or another host than the upload does");

    /// The upload as read: who, which ticket, the record (`content`) and the hash of its bytes.
    record Parsed(HostName host, TicketId id, TicketRecord content, String hash, String body) {
        static Parsed parsed(HostName host,
                             TicketId id,
                             TicketRecord content,
                             String hash,
                             String body) {
            return new Parsed(host, id, content, hash, body);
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
        return parsed(request).fold(cause -> Promise.success(RecordReply.badRequest(cause.message())),
                                    parsed -> connector.transactional(tx -> hostRow(tx, parsed)));
    }

    private static Result<Parsed> parsed(RecordRequest request) {
        return Result.all(HostName.hostName(request.host()),
                          TicketId.ticketId(request.id()),
                          Wire.MAPPER.readString(request.body(),
                                                 TicketRecord.class),
                          Sha256.hex(request.body().getBytes(StandardCharsets.UTF_8)))
                     .map((host, id, content, hash) -> Parsed.parsed(host,
                                                                     id,
                                                                     content,
                                                                     hash,
                                                                     request.body()))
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
            case Stored stored -> store(tx, parsed, stored);
            case Repeat _ -> Promise.success(RecordReply.repeated(parsed.hash()));
        };
    }

    private static Promise<RecordReply> store(SqlConnector tx, Parsed parsed, Stored stored) {
        return TicketRows.updates(List.of(stored.ticket()))
                         .async()
                         .flatMap(rows -> tx.batch(TicketRows.UPDATE, rows))
                         .flatMap(_ -> tx.update(INSERT,
                                                 parsed.id().value(),
                                                 parsed.hash(),
                                                 parsed.body()))
                         .map(_ -> RecordReply.stored(parsed.hash()));
    }

    record unused() implements RecordTransaction {}
}
