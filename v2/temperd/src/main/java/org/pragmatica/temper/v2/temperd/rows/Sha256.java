package org.pragmatica.temper.v2.temperd.rows;

import java.security.MessageDigest;
import java.util.HexFormat;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;


/// The SHA-256 of a byte array as lower-case hex: the name of a blob (TK2) the hash of an uploaded record (IB4) and what is stored of a builder's key ([HostKeys]). The JDK
/// guarantees the algorithm; the lookup is still an exception boundary, so it is lifted here and nowhere else.
public sealed interface Sha256 {
    static Result<String> hex(byte[] content) {
        return Result.lift(Causes::fromThrowable,
                           () -> MessageDigest.getInstance("SHA-256"))
                     .map(digest -> HexFormat.of().formatHex(digest.digest(content)));
    }

    record unused() implements Sha256 {}
}
