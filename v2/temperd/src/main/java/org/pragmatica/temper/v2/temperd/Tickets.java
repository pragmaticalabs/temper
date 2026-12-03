package org.pragmatica.temper.v2.temperd;

import org.pragmatica.aether.resource.db.Sql;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.aether.slice.annotation.Slice;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The Tickets slice (design 11.1). First slice: the read of one ticket row, the proof that routing, Terra keys, roles and the
/// database meet. `GET /api/v1/tickets/{id}` is served by [TicketsRoutes], not by a generated route: a generated route cannot
/// take a raw JSON body beside a path parameter, which the later routes need.
@Slice
public interface Tickets {
    /// The question of [#ticket]: which ticket.
    record TicketQuery(TicketId id) {
        public static TicketQuery ticketQuery(TicketId id) {
            return new TicketQuery(id);
        }
    }

    /// The part of a `tickets` row this slice answers (MARKED GUESS: the column choice; the full record and verdict of design
    /// 11.1 come with the Tickets slice proper).
    record TicketView(String id, String state, long lastSeq, int priority, String source) {
        public static TicketView ticketView(String id, String state, long lastSeq, int priority, String source) {
            return new TicketView(id, state, lastSeq, priority, source);
        }
    }

    Promise<Option<TicketView>> ticket(TicketQuery query);

    static Tickets tickets(@Sql SqlConnector connector) {
        return query -> find(connector, query);
    }

    private static Promise<Option<TicketView>> find(SqlConnector connector, TicketQuery query) {
        return connector.queryOptional("SELECT id, state, last_seq, priority, source FROM tickets WHERE id = ?",
                                       Tickets::view,
                                       query.id().value());
    }

    private static Result<TicketView> view(RowAccessor row) {
        return Result.all(row.getString("id"),
                          row.getString("state"),
                          row.getLong("last_seq"),
                          row.getInt("priority"),
                          row.getString("source"))
                     .map(TicketView::ticketView);
    }
}
