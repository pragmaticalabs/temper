package org.pragmatica.temper.v2.temperd.rows;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.RebookLink;
import org.pragmatica.temper.v2.controller.Submission;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.controller.TicketState;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.controller.VersionRefusal;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.DedupKey;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.rows.RowsError.CorruptRow;


/// The `tickets` table as the slices read and write it: the one column list, two SELECTs over it ([#SELECT] joins the stored
/// record, for the Tickets slice; [#SELECT_ROWS] does not, so a poll can lock the rows with `FOR UPDATE`, which PostgreSQL refuses
/// on the nullable side of an outer join), the one row decode that turns the columns into the controller core's [Ticket], and the
/// UPDATEs of a state ([#UPDATE_STATE]) and of a state with the sequence a poll bumps ([#UPDATE]). A row the decode cannot read is
/// a [CorruptRow] (500): no write of this application produces it.
/// MARKED GUESSES (V001 does not fix them): `spec` is [Spec] as the protocol's JSON writes it, `dedup_key` is [DedupKey] as
/// the same JSON, `state` and `state_detail` are [StateCodec]'s, `lane` is V002's column, `audit` is V003's append-only text.
public sealed interface TicketRows {
    String TABLE = "tickets";

    String COLUMNS = "t.id, t.spec::text AS spec, t.priority, t.submitted_at, t.deadline, t.budget, t.pin, t.pin IS NOT NULL AS pin_set, t.source,"
                   + " t.dedup_key, t.dedup_key IS NOT NULL AS dedup_key_set, t.last_seq, t.state, t.state_detail::text AS state_detail,"
                   + " t.state_detail IS NOT NULL AS state_detail_set, t.lane, t.parent, t.parent IS NOT NULL AS parent_set, t.rebook_of, t.rebook_of IS NOT NULL AS rebook_of_set, t.rebook_avoid,"
                   + " t.rebook_avoid IS NOT NULL AS rebook_avoid_set, t.rebook_hard, t.rebook_final,"
                   + " t.sealed_hash IS NOT NULL AS sealed_hash_set,"
                   + " t.budget_learned, t.budget_learned IS NOT NULL AS budget_learned_set, t.slot_small, t.slot_small IS NOT NULL AS slot_small_set";

    String SELECT_ROWS = "SELECT " + COLUMNS + " FROM tickets t";

    String SELECT = "SELECT " + COLUMNS
                  + ", r.raw AS record_raw, r.raw IS NOT NULL AS record_raw_set, r.hash AS record_hash, t.sealed_hash AS sealed_hash"
                  + " FROM tickets t LEFT JOIN records r ON r.id = t.id";

    String UPDATE_STATE = "UPDATE tickets SET state = ?, state_detail = ?::jsonb WHERE id = ?";
    String UPDATE = "UPDATE tickets SET state = ?, state_detail = ?::jsonb, last_seq = ? WHERE id = ?";
    String AUDIT = "UPDATE tickets SET audit = audit || ? WHERE id = ?";

    /// The `submit` row: `pin` and `dedup_key` are written through `NULLIF(?, '')` (none is the empty text, which neither a
    /// host name nor a key's JSON can be; `parent` likewise, an empty one being refused at parse; `budget_learned` through
    /// `NULLIF(?, -1)`), so no parameter is ever a null. `slot_small` is always written: the answer of this submit (temper#624).
    String INSERT = "INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, pin, source, dedup_key, last_seq, state,"
                  + " state_detail, lane, parent, budget_learned, slot_small) VALUES (?, ?::jsonb, ?, ?, ?, ?, NULLIF(?, ''), ?, NULLIF(?, ''), 0, ?,"
                  + " ?::jsonb, ?, NULLIF(?, ''), NULLIF(?, -1), ?)";

    /// The V011 columns of a row as read: the original's id and the host to avoid (none for a ticket that is not a re-book), and the two flags.
    record Rebooked(Option<String> of, Option<String> avoid, boolean hard, boolean exhausted) {
        public static final Rebooked NONE = new Rebooked(Option.none(), Option.none(), false, false);

        public static Rebooked rebooked(Option<String> of, Option<String> avoid, boolean hard, boolean exhausted) {
            return new Rebooked(of, avoid, hard, exhausted);
        }

        Result<Option<RebookLink>> link() {
            return Parsing.optionally(of,
                                      original -> Result.all(TicketId.ticketId(original),
                                                             Parsing.optionally(avoid, HostName::hostName))
                                                        .map((id, host) -> RebookLink.rebookLink(id,
                                                                                                 host,
                                                                                                 hard,
                                                                                                 exhausted)));
        }
    }

    /// The V017 and V013 columns a row's forecast is read from (temper#624): `slot_small` and `budget_learned`.
    record Forecasted(Option<Boolean> small, Option<Long> learned) {
        public static final Forecasted NONE = new Forecasted(Option.none(), Option.none());

        public static Forecasted forecasted(Option<Boolean> small, Option<Long> learned) {
            return new Forecasted(small, learned);
        }

        /// None for a row without `slot_small` (written before V017): it is offered as before. The peak is the learned booking
        /// where one was computed, else the booked budget, and never above the budget.
        Option<Submission.Forecast> forecast(long budget) {
            return small.map(isSmall -> Submission.Forecast.forecast(Math.min(learned.or(budget), budget),
                                                                     isSmall));
        }
    }

    /// A ticket as stored: the core's row, the lane it was submitted to, the lane that asked for it when another did, and its record,
    /// when one is stored.
    record Stored(Ticket ticket, String lane, Option<String> parent, Option<TicketRecord> record) {
        public static Stored stored(Ticket ticket, String lane, Option<String> parent, Option<TicketRecord> record) {
            return new Stored(ticket, lane, parent, record);
        }

        public Stored withTicket(Ticket next) {
            return new Stored(next, lane, parent, record);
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
               Option<VerifiedRecord> verified,
               Rebooked rebooked,
               Option<String> parent,
               Forecasted forecasted) {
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
                              Option<VerifiedRecord> verified) {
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
                           verified,
                           Rebooked.NONE,
                           Option.none(),
                           Forecasted.NONE);
        }

        /// The columns of a row read without its record (the [#SELECT_ROWS] shape).
        public static Raw columns(String id,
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
                                  String lane) {
            return raw(id,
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
                       Option.none());
        }

        Raw withRecord(Option<VerifiedRecord> record) {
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
                           record,
                           rebooked,
                           parent,
                           forecasted);
        }

        Raw withRebooked(Rebooked link) {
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
                           verified,
                           link,
                           parent,
                           forecasted);
        }

        Raw withParent(Option<String> asking) {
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
                           verified,
                           rebooked,
                           asking,
                           forecasted);
        }

        Raw withForecasted(Forecasted columns) {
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
                           verified,
                           rebooked,
                           parent,
                           columns);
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
                              StateCodec.refusals(stateDetail.or("{}")),
                              Result.success(verified.map(VerifiedRecord::record)),
                              rebooked.link())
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
                                 List<VersionRefusal> refused,
                                 Option<TicketRecord> stored,
                                 Option<RebookLink> link) {
            return Stored.stored(Ticket.ticket(Submission.submission(ticketId,
                                                                     parsedSpec,
                                                                     priority,
                                                                     submitted,
                                                                     due,
                                                                     budget,
                                                                     pinned,
                                                                     source,
                                                                     key,
                                                                     link).withForecast(forecasted.forecast(budget)),
                                               lastSeq,
                                               current,
                                               refused),
                                 lane,
                                 parent,
                                 stored);
        }
    }

    /// The row mapper of [#SELECT].
    /// Invariant R: the record is read as `raw` verified against `records.hash` and `tickets.sealed_hash` ([VerifiedRecord]), the only copy
    /// of the record; a chain that does not verify is a [CorruptRow] (500, `record-chain-broken`).
    static Result<Stored> stored(RowAccessor row) {
        return columns(row).flatMap(raw -> verifiedOf(row, raw))
                      .flatMap(Raw::parsed)
                      .flatMap(stored -> statedOf(row,
                                                  stored.ticket()).map(stored::withTicket));
    }

    /// The ticket with `tickets.sealed_hash` read as stated or not (`sealed_hash_set`): the column is the poll's statement, not part of the state.
    private static Result<Ticket> statedOf(RowAccessor row, Ticket ticket) {
        return row.getBoolean("sealed_hash_set")
                  .map(ticket::statedAs);
    }

    private static Result<Raw> verifiedOf(RowAccessor row, Raw raw) {
        return recorded(row).map(raw::withRecord)
                       .mapError(cause -> CorruptRow.corruptRow(TABLE,
                                                                raw.id(),
                                                                cause.message()));
    }

    private static Result<Option<VerifiedRecord>> recorded(RowAccessor row) {
        return row.getBoolean("record_raw_set")
                  .flatMap(present -> present
                                      ? chained(row).map(Option::some)
                                      : Result.success(Option.<VerifiedRecord> none()));
    }

    private static Result<VerifiedRecord> chained(RowAccessor row) {
        return Result.all(row.getBytes("record_raw"),
                          row.getString("record_hash"),
                          sealedHash(row))
                     .flatMap(VerifiedRecord::from);
    }

    /// The empty text for a ticket with no `sealed_hash`: no hash is empty, so a record without a statement never verifies.
    private static Result<String> sealedHash(RowAccessor row) {
        return Parsing.nullable(row, "sealed_hash", String.class).map(hash -> hash.or(""));
    }

    /// The row mapper of [#SELECT_ROWS]: the core's ticket, no record.
    static Result<Ticket> ticket(RowAccessor row) {
        return columns(row).flatMap(Raw::parsed)
                      .map(Stored::ticket)
                      .flatMap(ticket -> statedOf(row, ticket));
    }

    /// The UPDATE parameters of every row of `rows`, for one `batch` of [#UPDATE].
    static Result<List<Object[]>> updates(List<Ticket> rows) {
        return Result.allOf(rows.stream().map(TicketRows::update).toList());
    }

    /// The values of [#UPDATE_STATE], in its order.
    static Result<Object[]> stateParameters(Ticket ticket) {
        return StateCodec.encode(ticket.state(),
                                 ticket.refusals())
                         .map(columns -> new Object[]{columns.state(), columns.detail(), ticket.id()
                                                                                               .text()});
    }

    /// The values of [#INSERT], in its order: the ticket as `submit` leaves it (`WAITING`, sequence 0) in `lane`, asked for by `parent`,
    /// with the booking `learned` for it (#576), when one was, and whether it is `small` enough for the slot (temper#624).
    static Result<Object[]> insertParameters(Submission submission,
                                             String lane,
                                             Option<String> parent,
                                             Option<Long> learned,
                                             boolean small) {
        return Result.all(ProtocolJson.mapper().writeAsString(submission.spec()),
                          Parsing.optionally(submission.dedupKey(),
                                             key -> ProtocolJson.mapper().writeAsString(key)),
                          StateCodec.encode(Waiting.waiting()))
                     .map((spec, key, state) -> new Object[]{submission.id()
                                                                       .text(), spec, submission.priority(), submission.submittedAt()
                                                                                                                       .value(), submission.deadline()
                                                                                                                                           .value(), submission.budget(), submission.pin()
                                                                                                                                                                                    .map(HostName::text)
                                                                                                                                                                                    .or(""), submission.source(), key.or(""), state.state(), state.detail(), lane, parent.or(""), learned.or(-1L), small});
    }

    private static Result<Raw> columns(RowAccessor row) {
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
                          row.getString("lane"))
                     .map(Raw::columns)
                     .flatMap(raw -> rebookedOf(row).map(raw::withRebooked))
                     .flatMap(raw -> Parsing.nullable(row, "parent", String.class).map(raw::withParent))
                     .flatMap(raw -> forecastedOf(row).map(raw::withForecasted));
    }

    private static Result<Rebooked> rebookedOf(RowAccessor row) {
        return Result.all(Parsing.nullable(row, "rebook_of", String.class),
                          Parsing.nullable(row, "rebook_avoid", String.class),
                          row.getBoolean("rebook_hard"),
                          row.getBoolean("rebook_final"))
                     .map(Rebooked::rebooked);
    }

    private static Result<Forecasted> forecastedOf(RowAccessor row) {
        return Result.all(Parsing.nullable(row, "slot_small", Boolean.class),
                          Parsing.nullable(row, "budget_learned", Long.class))
                     .map(Forecasted::forecasted);
    }

    private static Result<Object[]> update(Ticket row) {
        return StateCodec.encode(row.state(),
                                 row.refusals())
                         .map(columns -> new Object[]{columns.state(), columns.detail(), row.lastSeq(), row.id()
                                                                                                           .text()});
    }

    private static Result<Instant> instant(RowAccessor row, String column) {
        return row.getObject(column, OffsetDateTime.class)
                  .map(OffsetDateTime::toInstant);
    }

    private static Result<DedupKey> dedupKey(String json) {
        return ProtocolJson.mapper().readString(json, DedupKey.class);
    }

    record unused() implements TicketRows {}
}
