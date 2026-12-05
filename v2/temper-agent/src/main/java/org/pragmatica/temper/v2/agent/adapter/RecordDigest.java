package org.pragmatica.temper.v2.agent.adapter;

import java.security.MessageDigest;
import java.util.HexFormat;

import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;


/// The sha-256 of bytes, lower-case hex: the hash a sealed record is known by (`sealed[{id,hash}]`, IB4). It takes bytes, never a
/// text, so the hash is of the bytes that are or will be in the file.
public sealed interface RecordDigest {
    static Result<String> sha256(byte[] bytes) {
        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<String>)() -> HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
    }

    record unused() implements RecordDigest {}
}
