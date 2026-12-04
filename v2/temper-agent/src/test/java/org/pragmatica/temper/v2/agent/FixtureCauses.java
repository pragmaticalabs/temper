package org.pragmatica.temper.v2.agent;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;

/// The typed cause of a failed result, for a test that asserts which failure it was.
final class FixtureCauses {
    private FixtureCauses() {}

    static Cause of(Result<?> result) {
        return result.fold(cause -> cause, ok -> null);
    }
}
