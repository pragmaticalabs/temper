package org.pragmatica.temper.v2.terms;

import java.util.regex.Pattern;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;


/// The sha-256 of the terms file as `temper-terms sha256` prints it (C-WP9-TERMS): exactly 64 lowercase hex characters. The
/// program is the only hasher; this type only holds what it printed.
public record Sha256(String value) {
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
    private static final Cause NOT_A_DIGEST = Causes.cause("A sha-256 is 64 lowercase hex characters");

    /// Every way in is checked by the type itself, as in `Bytes`.
    public Sha256(String value) {
        this.value = checked(value).unwrap();
    }

    public static Result<Sha256> sha256(String raw) {
        return checked(raw).map(Sha256::new);
    }

    private static Result<String> checked(String raw) {
        return Verify.ensure(raw, Verify.Is::matches, DIGEST, _ -> NOT_A_DIGEST);
    }
}
