package org.pragmatica.temper.v2.protocol.time;

import java.time.Instant;
import java.util.regex.Pattern;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.parse.DateTime;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The only time type of any temper v2 record (A1, L1): an instant, written as RFC 3339 UTC with seconds
/// (`2026-12-01T22:10:05Z`, a fraction only when the instant has one). `text()` is the one serializer; `utcInstant(String)`
/// is the one reader, and it refuses a time-of-day (`22:10`), an offset (`+01:00`) and a missing `Z`.
public record UtcInstant(Instant value) {
    public UtcInstant(Instant value) {
        this.value = value;
        Components.nonNull(this);
    }

    private static final Pattern RFC_3339_UTC = Pattern.compile("^\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(\\.\\d+)?Z$");

    private static final Fn1<Cause, String> NOT_A_UTC_INSTANT = Causes.forOneValue("Not an RFC 3339 UTC instant with seconds: %s");

    /// Every way in is checked by the type itself: the canonical constructor refuses an instant whose text the one reader
    /// would refuse (a year past 9999 or before 0, L2), so the writer's output is always the reader's input. A constructor has
    /// no failure channel but an exception; the JSON read turns it into a typed failure.
    public UtcInstant(Instant value) {
        value = checked(value).unwrap();
        this.value = value;
        Components.nonNull(this);
    }

    public static Result<UtcInstant> utcInstant(Instant value) {
        return checked(value).map(UtcInstant::new);
    }

    public static Result<UtcInstant> utcInstant(String raw) {
        return Verify.ensure(raw, Verify.Is::matches, RFC_3339_UTC, NOT_A_UTC_INSTANT)
                     .flatMap(DateTime::parseInstant)
                     .map(UtcInstant::new);
    }

    /// The reader the JSON mapper calls: a wire value that is not a UTC instant fails the whole read, as a mapper failure.
    public static UtcInstant fromWire(String raw) {
        return utcInstant(raw).unwrap();
    }

    private static Result<Instant> checked(Instant value) {
        return Option.option(value)
                     .map(Instant::toString)
                     .toResult(NOT_A_UTC_INSTANT.apply("null"))
                     .flatMap(text -> Verify.ensure(text, Verify.Is::matches, RFC_3339_UTC, NOT_A_UTC_INSTANT))
                     .map(_ -> value);
    }

    public String text() {
        return value.toString();
    }

    public boolean isBefore(UtcInstant other) {
        return value.isBefore(other.value);
    }
}
