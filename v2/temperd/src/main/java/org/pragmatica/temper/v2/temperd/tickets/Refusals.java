package org.pragmatica.temper.v2.temperd.tickets;

import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes.CompositeCause;
import org.pragmatica.temper.v2.controller.ControllerError.BudgetExceedsFleet;
import org.pragmatica.temper.v2.controller.ControllerError.BudgetExceedsHost;
import org.pragmatica.temper.v2.controller.ReadClock;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.SpecError.Refused;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.rows.ControllerClock;
import org.pragmatica.temper.v2.temperd.rows.Parsing;
import org.pragmatica.temper.v2.temperd.rows.UnreadableRows;
import org.pragmatica.temper.v2.temperd.tickets.Tickets.ListQuery;
import org.pragmatica.temper.v2.temperd.tickets.Tickets.SubmitAnswer;
import org.pragmatica.temper.v2.temperd.tickets.Tickets.SubmitCommand;
import org.pragmatica.temper.v2.temperd.tickets.Tickets.TicketServed;


/// The refused submits (design 3.1: `submit`, a refusal -> `SEALED(REFUSED)`): one row of `refusals` per refusal, written by its own
/// transaction after the submit's transaction rolled back, then the refusal is answered as before (`422`, now naming the ticket).
/// A refusal is a ticket the controller sealed at birth: `GET /api/v1/tickets/<id>` and the list serve it `SEALED(REFUSED(<reason>))`
/// with the cause, from the core's [Reading#refused]; it is never offered because the poll and the fleet read `tickets` only.
/// The refusals that seal: a spec the protocol refuses (its own reason) and a budget the fleet cannot hold (MARKED GUESS: reason
/// `budget-over-score-bound`, the one budget spelling the protocol has; the protocol is not changed here). Not sealed, with no
/// row (MARKED GUESS): a body or part that does not parse (`400`), a source the store does not hold and a pin to an unknown host
/// (`422`): none names a valid thing to refuse, and no `RefusalReason` fits.
sealed interface Refusals {
    String INSERT = "INSERT INTO refusals(id, lane, spec, source, reason, refused_at, parent)"
                  + " VALUES (?, ?, ?::jsonb, ?, ?, ?, NULLIF(?, ''))";

    String SELECT = "SELECT id, lane, source, reason, refused_at, parent, parent IS NOT NULL AS parent_set FROM refusals";
    String BY_ID = SELECT + " WHERE id = ?";
    String SEALED = "SEALED";

    Comparator<TicketServed> ORDER = Comparator.comparing((TicketServed served) -> served.submittedAt()
                                                                                         .value()).thenComparing(TicketServed::id);

    /// A refusal as stored.
    record RefusedRow(TicketId id,
                      String lane,
                      Option<String> parent,
                      String source,
                      RefusalReason reason,
                      UtcInstant at) {
        public static RefusedRow refusedRow(TicketId id,
                                            String lane,
                                            Option<String> parent,
                                            String source,
                                            RefusalReason reason,
                                            UtcInstant at) {
            return new RefusedRow(id, lane, parent, source, reason, at);
        }
    }

    /// The reason a failed submit is sealed with, none for a failure that seals nothing.
    static Option<RefusalReason> reasonOf(Cause cause) {
        return switch (cause) {
            case Refused refused -> Option.some(refused.reason());
            case BudgetExceedsFleet _, BudgetExceedsHost _ -> Option.some(RefusalReason.BUDGET_OVER_SCORE_BOUND);
            case CompositeCause composite -> firstReason(composite);
            default -> Option.none();
        };
    }

    /// A composite of failures (several parts of one request failed together) is sealed for the first member that names a reason.
    private static Option<RefusalReason> firstReason(CompositeCause composite) {
        return composite.stream()
                        .map(Refusals::reasonOf)
                        .filter(Option::isPresent)
                        .findFirst()
                        .orElseGet(Option::none);
    }

    /// The answer to a failed submit: a refusal the design seals is written as the ticket it seals, any other failure stays what it was.
    static Promise<SubmitAnswer> refusal(SqlConnector connector, SubmitCommand command, Cause cause) {
        return reasonOf(cause).fold(() -> cause.<SubmitAnswer> promise(),
                                    reason -> seal(connector, command, cause, reason));
    }

    /// The row of the refusal of `command`, then the `422` that names its ticket. The submit's own failure is re-raised as a refusal
    /// carrying the id, not absorbed: the caller still gets its refusal, and now the id of the ticket that records it. A failed write
    /// of the row fails the request with that failure (nothing is dropped: no id is named that no row holds).
    private static Promise<SubmitAnswer> seal(SqlConnector connector,
                                              SubmitCommand command,
                                              Cause cause,
                                              RefusalReason reason) {
        return Promise.all(ControllerClock.read().map(ReadClock::now).async(),
                           ProtocolJson.mapper().writeAsString(command.spec()).async())
                      .flatMap((at, spec) -> written(connector,
                                                     command,
                                                     cause,
                                                     reason,
                                                     TicketId.fresh(),
                                                     at,
                                                     spec));
    }

    private static Promise<SubmitAnswer> written(SqlConnector connector,
                                                 SubmitCommand command,
                                                 Cause cause,
                                                 RefusalReason reason,
                                                 TicketId id,
                                                 UtcInstant at,
                                                 String spec) {
        return connector.update(INSERT,
                                id.text(),
                                command.lane(),
                                spec,
                                command.source(),
                                reason.text(),
                                at.value(),
                                command.parent().or(""))
                        .flatMap(_ -> SubmitRefused.submitRefused(cause, reason, id).<SubmitAnswer> promise());
    }

    /// The refusal `id`, served as a sealed ticket.
    static Promise<Option<TicketServed>> served(SqlConnector connector, TicketId id) {
        return connector.queryOptional(BY_ID,
                                       Refusals::row,
                                       id.text())
                        .flatMap(found -> found.fold(() -> Promise.success(Option.<TicketServed> none()),
                                                     Refusals::servedRow));
    }

    private static Promise<Option<TicketServed>> servedRow(RefusedRow row) {
        return TicketServed.refused(row)
                           .map(Option::some)
                           .async();
    }

    /// The refusals the list asks for (lane, state and `since` as for a ticket; a refusal has no host), merged oldest first.
    static Promise<List<TicketServed>> listed(SqlConnector connector, ListQuery query, List<TicketServed> tickets) {
        return connector.queryList(SELECT, Refusals::columns)
                        .map(rows -> matching(query, rows))
                        .map(refused -> Stream.concat(tickets.stream(),
                                                      refused.stream())
                                              .sorted(ORDER)
                                              .toList());
    }

    private static List<TicketServed> matching(ListQuery query, List<RefusalColumns> rows) {
        return rows.stream()
                   .filter(row -> matches(query, row))
                   .map(Refusals::listedRow)
                   .toList();
    }

    /// FER (#556): a refusal that cannot be decoded or served is listed `UNREADABLE` with its plain columns and the others are
    /// listed; its id raises `ticket-unreadable`. The columns a refusal has no value for read as in [TicketServed#refused].
    private static TicketServed listedRow(RefusalColumns row) {
        var id = row.id().text();

        return row.decoded()
                  .flatMap(TicketServed::refused)
                  .onSuccess(_ -> UnreadableRows.served(id))
                  .onFailure(cause -> UnreadableRows.unserved(id, cause))
                  .or(() -> TicketServed.unreadable(id,
                                                    row.lane(),
                                                    row.parent(),
                                                    0,
                                                    0,
                                                    row.at(),
                                                    row.at(),
                                                    0,
                                                    Option.none(),
                                                    row.source()));
    }

    private static boolean matches(ListQuery query, RefusalColumns row) {
        return query.lane()
                    .map(row::isOfLane)
                    .or(true)
               && query.host()
                       .isEmpty()
               && query.state()
                       .map(SEALED::equals)
                       .or(true)
               && query.since()
                       .map(since -> !row.at()
                                         .value()
                                         .isBefore(since.value()))
                       .or(true);
    }

    private static Result<RefusedRow> row(RowAccessor row) {
        return columns(row).flatMap(RefusalColumns::decoded);
    }

    private static Result<RefusalColumns> columns(RowAccessor row) {
        return Result.all(row.getString("id").flatMap(TicketId::ticketId),
                          row.getString("lane"),
                          Parsing.nullable(row, "parent", String.class),
                          row.getString("source"),
                          row.getString("reason"),
                          row.getObject("refused_at", OffsetDateTime.class)
                             .flatMap(at -> UtcInstant.utcInstant(at.toInstant())))
                     .map(RefusalColumns::refusalColumns);
    }

    /// The columns of a `refusals` row, the reason not yet parsed.
    record RefusalColumns(TicketId id,
                          String lane,
                          Option<String> parent,
                          String source,
                          String reason,
                          UtcInstant at) {
        static RefusalColumns refusalColumns(TicketId id,
                                             String lane,
                                             Option<String> parent,
                                             String source,
                                             String reason,
                                             UtcInstant at) {
            return new RefusalColumns(id, lane, parent, source, reason, at);
        }

        /// Whether the list of `wanted` holds this refusal: its own lane's or its parent lane's.
        boolean isOfLane(String wanted) {
            return lane.equals(wanted) || parent.map(wanted::equals)
                                                .or(false);
        }

        Result<RefusedRow> decoded() {
            return RefusalReason.refusalReason(reason).map(parsed -> RefusedRow.refusedRow(id,
                                                                                           lane,
                                                                                           parent,
                                                                                           source,
                                                                                           parsed,
                                                                                           at));
        }
    }

    /// The 422 of a submit the controller refused and sealed (design 3.1, `SEALED(REFUSED)`): the refusal's own message, then the id of
    /// the ticket that records it, which `GET /api/v1/tickets/{id}` serves as `SEALED` with verdict `REFUSED(<reason>)`.
    record SubmitRefused(RefusalReason reason, TicketId id, String message) implements Cause {
        public static SubmitRefused submitRefused(Cause refusal, RefusalReason reason, TicketId id) {
            return new SubmitRefused(reason,
                                     id,
                                     refusal.message() + " (sealed as ticket " + id.text() + ")");
        }
    }

    record unused() implements Refusals {}
}
