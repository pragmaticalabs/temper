package org.pragmatica.temper.v2.terms;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;


/// A byte quantity printed by `temper-terms` (r2 §1.1: integer bytes, no unit suffix). Never negative.
public record Bytes(long value) {
    private static final Cause NEGATIVE = Causes.cause("A byte quantity is not negative");

    /// Every way in is checked by the type itself: the canonical constructor refuses what `bytes` refuses (the protocol
    /// module's precedent for a record whose invariant a constructor must hold).
    public Bytes(long value) {
        this.value = checked(value).unwrap();
    }

    public static Result<Bytes> bytes(long raw) {
        return checked(raw).map(Bytes::new);
    }

    private static Result<Long> checked(long raw) {
        return Verify.ensure(raw, Verify.Is::nonNegative, NEGATIVE);
    }
}
