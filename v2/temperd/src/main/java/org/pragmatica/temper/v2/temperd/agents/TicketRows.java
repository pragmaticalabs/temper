package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.Submission;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.DedupKey;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// The `tickets` table as the core's [Ticket]: the one SELECT list, the row mapper and the UPDATE of the columns a poll writes
/// (`state`, `state_detail`, `last_seq`: the submission columns never change after submit, VR1). Times are read as RFC 3339 UTC
/// text so [UtcInstant] reads them (`to_char`), and nullable columns arrive as `''` (see [Wire]).
/// MARKED GUESS: `spec` and `dedup_key` hold the JSON of the protocol mapper (`Spec`, `DedupKey`): the Tickets slice that writes
/// them must write the same.
sealed interface TicketRows {
    String SELECT = "SELECT id, spec::text AS spec, priority, " + utc("submitted_at")
                  + " AS submitted_at, " + utc("deadline")
                  + " AS deadline, budget, COALESCE(pin, '') AS pin, source, COALESCE(dedup_key, '') AS dedup_key, last_seq,"
                  + " state, COALESCE(state_detail::text, '{}') AS state_detail FROM tickets";

    String UPDATE = "UPDATE tickets SET state = ?, state_detail = ?::jsonb, last_seq = ? WHERE id = ?";

    static String utc(String column) {
        return "to_char(" + column + " AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.US\"Z\"')";
    }

    static Result<Ticket> ticket(RowAccessor row) {
        return Result.all(submission(row),
                          row.getLong("last_seq"),
                          Result.all(row.getString("state"),
                                     row.getString("state_detail")
                                        .flatMap(text -> Wire.MAPPER.readString(text, StateDetail.class)))
                                .flatMap((name, detail) -> detail.state(name)))
                     .map(Ticket::ticket);
    }

    /// The UPDATE parameters of every row of `rows`, for one `batch`.
    static Result<List<Object[]>> updates(List<Ticket> rows) {
        return Result.allOf(rows.stream().map(TicketRows::update).toList());
    }

    private static Result<Object[]> update(Ticket row) {
        return Wire.MAPPER.writeAsString(StateDetail.of(row.state())).map(detail -> new Object[]{StateDetail.name(row.state()), detail, row.lastSeq(), row.id()
                                                                                                                                                          .value()});
    }

    private static Result<Submission> submission(RowAccessor row) {
        return Result.all(row.getString("id").flatMap(TicketId::ticketId),
                          row.getString("spec").flatMap(text -> Wire.MAPPER.readString(text, Spec.class)),
                          row.getInt("priority"),
                          row.getString("submitted_at").flatMap(text -> UtcInstant.utcInstant(text)),
                          row.getString("deadline").flatMap(text -> UtcInstant.utcInstant(text)),
                          row.getLong("budget"),
                          row.getString("pin").flatMap(TicketRows::pin),
                          row.getString("source"),
                          row.getString("dedup_key").flatMap(text -> Wire.optional(text, DedupKey.class)))
                     .map(Submission::submission);
    }

    private static Result<Option<HostName>> pin(String text) {
        return Option.option(text)
                     .filter(Verify.Is::present)
                     .fold(() -> Result.success(Option.<HostName> none()),
                           name -> HostName.hostName(name).map(Option::some));
    }

    record unused() implements TicketRows {}
}
