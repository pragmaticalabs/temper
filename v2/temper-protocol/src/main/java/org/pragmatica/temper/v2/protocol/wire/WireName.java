package org.pragmatica.temper.v2.protocol.wire;

import java.util.Arrays;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;

/// An enum constant with one wire name, the spelling of the design's tables (`docker-restart`, `missing-classes`).
/// The name is the only wire form of the constant; `parse` is the only way back from it.
public interface WireName {
    String text();

    static <E extends WireName> Result<E> parse(E[] constants, String text, Fn1<Cause, String> unknown) {
        return Option.from(Arrays.stream(constants)
                                 .filter(constant -> constant.text()
                                                             .equals(text))
                                 .findFirst())
                     .toResult(unknown.apply(text));
    }
}
