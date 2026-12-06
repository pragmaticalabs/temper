package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;


/// The sha256 of a text's UTF-8 bytes, lower-case hex: the hash `mutants.json` and a restored file are checked by.
public sealed interface Digests {
    static Result<String> sha256(String text) {
        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<String>)() -> HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))));
    }

    record unused() implements Digests {}
}
