package org.pragmatica.temper.v2.temperd.rows;

import java.util.stream.Stream;

import org.pragmatica.aether.resource.db.RowMapper;
import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;


/// One ticket row as a list reads it (#556): what the decode gave, or, when this release cannot decode the row, what its columns say. One bad
/// row never fails the read of the others; the caller decides what an unreadable one means for it, and none seals, offers or changes it.
public sealed interface RowRead<T> {
    record Decoded<T>(T value) implements RowRead<T> {
        public static <T> Decoded<T> decoded(T value) {
            return new Decoded<>(value);
        }
    }

    record Unreadable<T>(UnreadableRow row) implements RowRead<T> {
        public static <T> Unreadable<T> unreadable(UnreadableRow row) {
            return new Unreadable<>(row);
        }
    }

    /// `mapper` ([TicketRows#ticket]: the columns alone) as a mapper that fails only when the plain columns themselves cannot be read. A row it
    /// cannot decode raises the alarm; one it decodes clears none, because the record chain was not looked at.
    static <T> RowMapper<RowRead<T>> reading(Fn1<Result<T>, RowAccessor> mapper) {
        return row -> mapper.apply(row)
                            .fold(cause -> unreadable(row, cause),
                                  value -> Result.success(Decoded.decoded(value)));
    }

    /// As [#reading], for the mapper that also verifies the record chain ([TicketRows#stored]): the only read that clears a row's alarm.
    static <T> RowMapper<RowRead<T>> readingWithChain(Fn1<Result<T>, RowAccessor> mapper) {
        return row -> mapper.apply(row)
                            .fold(cause -> unreadable(row, cause),
                                  value -> row.getString("id")
                                              .onSuccess(UnreadableRows::read)
                                              .map(_ -> Decoded.decoded(value)));
    }

    private static <T> Result<RowRead<T>> unreadable(RowAccessor row, Cause cause) {
        return UnreadableRow.fromColumns(row)
                            .onSuccess(bad -> UnreadableRows.met(bad, cause))
                            .map(Unreadable::unreadable);
    }

    /// For an act that must write the row: the decoded value, else the refusal that names the row's id.
    default Result<T> decodedOr(Fn1<? extends Cause, String> refusal) {
        return switch (this) {
            case Decoded<T>(var value) -> Result.success(value);
            case Unreadable<T>(var row) -> refusal.apply(row.id()).result();
        };
    }

    default Stream<T> decodedOnly() {
        return this instanceof Decoded<T>(var value)
               ? Stream.of(value)
               : Stream.empty();
    }

    default Stream<UnreadableRow> unreadableOnly() {
        return this instanceof Unreadable<T>(var row)
               ? Stream.of(row)
               : Stream.empty();
    }
}
