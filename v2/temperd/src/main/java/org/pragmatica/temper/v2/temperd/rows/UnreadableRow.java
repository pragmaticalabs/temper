package org.pragmatica.temper.v2.temperd.rows;

import java.time.OffsetDateTime;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// The columns of a `tickets` row that this release cannot decode, none of them parsed beyond its column type.
public record UnreadableRow(String id,
                            String lane,
                            String state,
                            Option<String> stateDetail,
                            int priority,
                            UtcInstant submittedAt,
                            UtcInstant deadline,
                            long budget,
                            Option<String> pin,
                            String source,
                            long lastSeq,
                            Option<String> parent) {
    /// The budget this row still keeps from `host` as an open offer: its `budget` while `OFFERED` there for less than [Ticket#OFFER_LIFETIME]
    /// before `now`, else 0. The state decodes apart from the spec; a state that does not decode has no readable offer time,
    /// so its lifetime runs from the first poll of this process that met it (the caller selected the row by that host or by a reported id).
    public long offeredBudget(HostName host, UtcInstant now) {
        return "OFFERED".equals(state) && freshOffer(host, now)
               ? budget
               : 0;
    }

    private boolean freshOffer(HostName host, UtcInstant now) {
        return StateCodec.decode(state,
                                 stateDetail.or("{}"))
                         .map(decoded -> decoded instanceof Offered offered
                                         && offered.host()
                                                   .equals(host)
                                         && withinLifetime(offered.at(),
                                                           now))
                         .or(() -> withinLifetime(UnreadableRows.undatedOfferSince(id, now),
                                                  now));
    }

    private static boolean withinLifetime(UtcInstant since, UtcInstant now) {
        return now.value()
                  .isBefore(since.value().plus(Ticket.OFFER_LIFETIME));
    }

    static Result<UnreadableRow> fromColumns(RowAccessor row) {
        return Result.all(row.getString("id"),
                          row.getString("lane"),
                          row.getString("state"),
                          Parsing.nullable(row, "state_detail", String.class),
                          row.getInt("priority"),
                          time(row, "submitted_at"),
                          time(row, "deadline"),
                          row.getLong("budget"),
                          Parsing.nullable(row, "pin", String.class),
                          row.getString("source"),
                          row.getLong("last_seq"),
                          Parsing.nullable(row, "parent", String.class))
                     .map(UnreadableRow::new);
    }

    private static Result<UtcInstant> time(RowAccessor row, String column) {
        return row.getObject(column, OffsetDateTime.class)
                  .map(OffsetDateTime::toInstant)
                  .flatMap(UtcInstant::utcInstant);
    }
}
