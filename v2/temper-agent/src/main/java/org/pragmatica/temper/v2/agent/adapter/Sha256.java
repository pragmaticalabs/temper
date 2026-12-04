package org.pragmatica.temper.v2.agent.adapter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;


/// The sha-256 of a text's UTF-8 bytes, lower-case hex: the digest of the terms file the poll reports as `terms_sha256`.
public sealed interface Sha256 {
    static Result<String> of(String text) {
        return Result.lift(Causes::fromThrowable,
                           () -> HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))));
    }

    record unused() implements Sha256 {}
}
