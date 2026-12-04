package org.pragmatica.temper.v2.temperd.rows;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The one parse the row decoders and the slices share: an optional column that is parsed when present.
public sealed interface Parsing {
    static <T, R> Result<Option<R>> optionally(Option<T> value, Fn1<Result<R>, T> parse) {
        return value.fold(() -> Result.success(Option.<R> none()),
                          present -> parse.apply(present)
                                          .map(Option::some));
    }

    /// A column that may hold NULL, read through `getObject` guarded by its `<column>_set` flag (`<column> IS NOT NULL`
    /// in the SELECT): the JDBC row accessor of the pinned release has no `getOptional`, and `getObject` fails on a NULL.
    /// The value column is read only when the flag is true; a NULL is `none`, never a failure.
    static <V> Result<Option<V>> nullable(RowAccessor row, String column, Class<V> type) {
        return row.getBoolean(column + "_set")
                  .flatMap(present -> present(row, column, type, present));
    }

    private static <V> Result<Option<V>> present(RowAccessor row, String column, Class<V> type, boolean present) {
        return Option.option(present)
                     .filter(Boolean::booleanValue)
                     .fold(() -> Result.success(Option.<V> none()),
                           _ -> row.getObject(column, type)
                                   .map(Option::some));
    }

    record unused() implements Parsing {}
}
