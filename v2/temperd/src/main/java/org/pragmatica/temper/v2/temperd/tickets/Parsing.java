package org.pragmatica.temper.v2.temperd.tickets;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The one parse the row decoders share: an optional column that is parsed when present.
public sealed interface Parsing {
    static <T, R> Result<Option<R>> optionally(Option<T> value, Fn1<Result<R>, T> parse) {
        return value.fold(() -> Result.success(Option.<R> none()),
                          present -> parse.apply(present)
                                          .map(Option::some));
    }

    /// A column that may hold NULL, read through `getObject`: the JDBC row accessor of the pinned release does not implement
    /// `getOptional`, and a NULL is an absent value (`none`), not a failure.
    static <V> Result<Option<V>> nullable(RowAccessor row, String column, Class<V> type) {
        return row.getObject(column, type)
                  .map(Option::option);
    }

    record unused() implements Parsing {}
}
