package org.pragmatica.temper.v2.temperd.rows;

import java.time.OffsetDateTime;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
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
                            long lastSeq) {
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
                          row.getLong("last_seq"))
                     .map(UnreadableRow::new);
    }

    private static Result<UtcInstant> time(RowAccessor row, String column) {
        return row.getObject(column, OffsetDateTime.class)
                  .map(OffsetDateTime::toInstant)
                  .flatMap(UtcInstant::utcInstant);
    }
}
