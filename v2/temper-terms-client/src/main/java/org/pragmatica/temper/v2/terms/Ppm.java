package org.pragmatica.temper.v2.terms;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;


/// The term `m`, carried as an integer in parts per million (r3 §1: marked choice). Never negative.
public record Ppm(long value) {
    private static final Cause NEGATIVE = Causes.cause("A ppm value is not negative");

    /// Every way in is checked by the type itself, as in `Bytes`.
    public Ppm(long value) {
        this.value = checked(value).unwrap();
    }

    public static Result<Ppm> ppm(long raw) {
        return checked(raw).map(Ppm::new);
    }

    private static Result<Long> checked(long raw) {
        return Verify.ensure(raw, Verify.Is::nonNegative, NEGATIVE);
    }
}
