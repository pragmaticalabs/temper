package org.pragmatica.temper.v2.terms;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;


/// STUB (red-first commit): the real value type comes with the code commit.
public record Sha256(String value) {
    public static Result<Sha256> sha256(String raw) {
        return Causes.cause("Sha256 not implemented").result();
    }
}
