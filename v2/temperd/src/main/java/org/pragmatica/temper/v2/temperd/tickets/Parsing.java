package org.pragmatica.temper.v2.temperd.tickets;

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

    record unused() implements Parsing {}
}
