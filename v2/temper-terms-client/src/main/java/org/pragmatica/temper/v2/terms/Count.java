package org.pragmatica.temper.v2.terms;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;


/// A plain unitless integer printed by `temper-terms`: the two sysctl terms (`min_free_kbytes`, `watermark_scale_factor`: the
/// host's own values, E3) and the schema version. Never negative.
public record Count(long value) {
    private static final Cause NEGATIVE = Causes.cause("A count is not negative");

    /// Every way in is checked by the type itself, as in `Bytes`.
    public Count(long value) {
        this.value = checked(value).unwrap();
    }

    public static Result<Count> count(long raw) {
        return checked(raw).map(Count::new);
    }

    private static Result<Long> checked(long raw) {
        return Verify.ensure(raw, Verify.Is::nonNegative, NEGATIVE);
    }
}
