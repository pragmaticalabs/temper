package org.pragmatica.temper.v2.temperd.agents;

import java.nio.charset.StandardCharsets;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.temperd.agents.Agents.RecordFetch;
import org.pragmatica.temper.v2.temperd.agents.Agents.RecordServed;


/// RP-B 14b: the stored record as it was stored. One statement over `records` and `archives` (both rows are written by the one upload
/// transaction, so a record has its archive row). The record is served as the exact text that was hashed (`records.raw`), never as the
/// JSONB `body`, which reorders keys; a row with no raw bytes (written before the column existed) is not served, since its hash could
/// not be checked against what is sent.
sealed interface RecordRead {
    String SELECT = "SELECT r.hash, r.raw, a.log_tail, a.reports FROM records r JOIN archives a ON a.id = r.id"
                  + " WHERE r.id = ? AND octet_length(r.raw) > 0";

    static Promise<Option<RecordServed>> record(SqlConnector connector, RecordFetch request) {
        return connector.queryOptional(SELECT, RecordRead::served, request.id());
    }

    private static Result<RecordServed> served(RowAccessor row) {
        return Result.all(row.getString("hash"),
                          row.getBytes("raw").map(RecordRead::text),
                          row.getBytes("log_tail").map(RecordRead::text),
                          row.getBytes("reports").map(RecordRead::text))
                     .map(RecordServed::recordServed);
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    record unused() implements RecordRead {}
}
