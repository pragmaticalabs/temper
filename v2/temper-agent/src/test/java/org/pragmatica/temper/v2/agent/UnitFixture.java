package org.pragmatica.temper.v2.agent;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;

/// What the unit-layer tests read out of a `Result`: its failure cause or its message.
final class UnitFixture {
    private UnitFixture() {}

    static String messageOf(Result<?> result) {
        return result.fold(Cause::message, ok -> "");
    }

    static Cause causeOf(Result<?> result) {
        return result.fold(cause -> cause, ok -> null);
    }
}
