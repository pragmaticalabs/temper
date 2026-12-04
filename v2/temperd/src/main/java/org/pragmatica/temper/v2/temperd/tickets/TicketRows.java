package org.pragmatica.temper.v2.temperd.tickets;

import java.time.Instant;
import java.time.OffsetDateTime;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.Submission;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.controller.TicketState;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.DedupKey;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.tickets.TicketsError.CorruptRow;


/// The `tickets` table as the Tickets slice reads and writes it: one SELECT (the ticket joined to its stored record, when the
/// ticket is `INGESTED`), one row decode that turns the columns into the controller core's [Ticket], and the one UPDATE of a
/// state. A row the decode cannot read is a [CorruptRow] (500): no write of this application produces it.
/// MARKED GUESSES (V001 does not fix them): `spec` is [Spec] as the protocol's JSON writes it, `dedup_key` is [DedupKey] as
/// the same JSON, `state` and `state_detail` are [StateCodec]'s, `lane` is V002's column.
public sealed interface TicketRows {
    String TABLE = "tickets";

    String SELECT = "SELECT t.id, t.spec::text AS spec, t.priority, t.submitted_at, t.deadline, t.budget, t.pin, t.pin IS NOT NULL AS pin_set, t.source,"
                  + " t.dedup_key, t.dedup_key IS NOT NULL AS dedup_key_set, t.last_seq, t.state, t.state_detail::text AS state_detail,"
                  + " t.state_detail IS NOT NULL AS state_detail_set, t.lane,"
                  + " r.body::text AS record_body, r.body IS NOT NULL AS record_body_set FROM tickets t LEFT JOIN records r ON r.id = t.id";

    String UPDATE_STATE = "UPDATE tickets SET state = ?, state_detail = ?::jsonb WHERE id = ?";

    /// A ticket as stored: the core's row, the lane it was submitted to and its record, when one is stored.
    record Stored(Ticket ticket, String lane, Option<TicketRecord> record) {
        public static Stored stored(Ticket ticket, String lane, Option<TicketRecord> record) {
            return new Stored(ticket, lane, record);
        }

        public Stored withTicket(Ticket next) {
            return new Stored(next, lane, record);
        }
    }

    /// The columns of one row, before any is parsed.
    record Raw(String id,
               String spec,
               int priority,
               Instant submittedAt,
               Instant deadline,
               long budget,
               Option<String> pin,
               String source,
               Option<String> dedupKey,
               long lastSeq,
               String state,
               Option<String> stateDetail,
               String lane,
               Option<String> recordBody) {
        public static Raw raw(String id,
                              String spec,
                              int priority,
                              Instant submittedAt,
                              Instant deadline,
                              long budget,
                              Option<String> pin,
                              String source,
                              Option<String> dedupKey,
                              long lastSeq,
                              String state,
                              Option<String> stateDetail,
                              String lane,
                              Option<String> recordBody) {
            return new Raw(id,
                           spec,
                           priority,
                           submittedAt,
                           deadline,
                           budget,
                           pin,
                           source,
                           dedupKey,
                           lastSeq,
                           state,
                           stateDetail,
                           lane,
                           recordBody);
        }

        Result<Stored> parsed() {
            return Result.all(TicketId.ticketId(id),
                              ProtocolJson.mapper().readString(spec, Spec.class),
                              UtcInstant.utcInstant(submittedAt),
                              UtcInstant.utcInstant(deadline),
                              Parsing.optionally(pin, HostName::hostName),
                              Parsing.optionally(dedupKey, TicketRows::dedupKey),
                              StateCodec.decode(state,
                                                stateDetail.or("{}")),
                              Parsing.optionally(recordBody, TicketRows::record))
                         .map(this::assembled)
                         .mapError(cause -> CorruptRow.corruptRow(TABLE,
                                                                  id,
                                                                  cause.message()));
        }

        private Stored assembled(TicketId ticketId,
                                 Spec parsedSpec,
                                 UtcInstant submitted,
                                 UtcInstant due,
                                 Option<HostName> pinned,
                                 Option<DedupKey> key,
                                 TicketState current,
                                 Option<TicketRecord> stored) {
            return Stored.stored(Ticket.ticket(Submission.submission(ticketId,
                                                                     parsedSpec,
                                                                     priority,
                                                                     submitted,
                                                                     due,
                                                                     budget,
                                                                     pinned,
                                                                     source,
                                                                     key),
                                               lastSeq,
                                               current),
                                 lane,
                                 stored);
        }
    }

    /// The row mapper of [#SELECT].
    static Result<Stored> stored(RowAccessor row) {
        return Result.all(row.getString("id"),
                          row.getString("spec"),
                          row.getInt("priority"),
                          instant(row, "submitted_at"),
                          instant(row, "deadline"),
                          row.getLong("budget"),
                          Parsing.nullable(row, "pin", String.class),
                          row.getString("source"),
                          Parsing.nullable(row, "dedup_key", String.class),
                          row.getLong("last_seq"),
                          row.getString("state"),
                          Parsing.nullable(row, "state_detail", String.class),
                          row.getString("lane"),
                          Parsing.nullable(row, "record_body", String.class))
                     .map(Raw::raw)
                     .flatMap(Raw::parsed);
    }

    /// The values of [#UPDATE_STATE], in its order.
    static Result<Object[]> stateParameters(Ticket ticket) {
        return StateCodec.encode(ticket.state()).map(columns -> new Object[]{columns.state(), columns.detail(), ticket.id()
                                                                                                                      .text()});
    }

    private static Result<Instant> instant(RowAccessor row, String column) {
        return row.getObject(column, OffsetDateTime.class)
                  .map(OffsetDateTime::toInstant);
    }

    private static Result<DedupKey> dedupKey(String json) {
        return ProtocolJson.mapper().readString(json, DedupKey.class);
    }

    private static Result<TicketRecord> record(String json) {
        return ProtocolJson.mapper().readString(json, TicketRecord.class);
    }

    record unused() implements TicketRows {}
}
