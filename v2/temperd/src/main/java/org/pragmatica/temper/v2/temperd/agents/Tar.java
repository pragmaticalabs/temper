package org.pragmatica.temper.v2.temperd.agents;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;


/// The archive of a record (delta-log-laneclose 1.1): an uncompressed POSIX (ustar) tar. This reads only what ingest needs: the regular
/// members by name, with their bytes. The archive is canonical (round 1 F1): a tar that names one member twice is not read, because a
/// reader that keeps the first and one that keeps the last would see two different archives under one hash; the reader here is the
/// enforcer, so no check after it can be shown a member that the bytes stored contradict. A header whose checksum or `ustar` magic is wrong (a gzip stream, any other format) is not a tar;
/// a member is read at its declared size and the archive must hold its bytes. MARKED GUESS: the writer is the agent's seal (lane
/// RP-A); a name over 100 bytes (the ustar `prefix` field) is not read, and the members ingest names are short.
record Tar(Map<String, byte[]> members) {
    private static final Cause NOT_A_TAR = Causes.cause("Not an uncompressed ustar tar");
    private static final int BLOCK = 512;
    private static final int NAME = 100;
    private static final int SIZE_AT = 124;
    private static final int SIZE_LENGTH = 12;
    private static final int CHECKSUM_AT = 148;
    private static final int CHECKSUM_LENGTH = 8;
    private static final int TYPE_AT = 156;
    private static final int MAGIC_AT = 257;

    static Result<Tar> parsed(byte[] bytes) {
        return Result.lift(Causes::fromThrowable, () -> read(bytes)).flatMap(read -> read.toResult(NOT_A_TAR));
    }

    /// The members are read by header: a block of zeros ends the archive. A header that is no ustar header (checksum, magic, size past
    /// the end), a member name that repeats, or an archive with no member is none; a malformed number or range is an exception of the JDK, lifted by [#parsed].
    private static Option<Tar> read(byte[] bytes) {
        var members = new LinkedHashMap<String, byte[]>();
        var at = 0;
        var wellFormed = true;

        while (wellFormed && at + BLOCK <= bytes.length && !zeros(bytes, at)) {
            var header = Arrays.copyOfRange(bytes, at, at + BLOCK);
            var size = octal(header, SIZE_AT, SIZE_LENGTH);
            var end = at + BLOCK + size;

            wellFormed = end <= bytes.length && ustar(header);
            if (wellFormed && (header[TYPE_AT] == '0' || header[TYPE_AT] == 0)) {
                wellFormed = members.putIfAbsent(text(header, 0, NAME), Arrays.copyOfRange(bytes, at + BLOCK, end)) == null;
            }

            at = at + BLOCK + (size + BLOCK - 1) / BLOCK * BLOCK;
        }

        return wellFormed && !members.isEmpty()
               ? Option.some(new Tar(members))
               : Option.none();
    }

    private static boolean ustar(byte[] header) {
        return "ustar".equals(text(header, MAGIC_AT, 5)) && checksum(header) == octal(header,
                                                                                      CHECKSUM_AT,
                                                                                      CHECKSUM_LENGTH);
    }

    private static long checksum(byte[] header) {
        var sum = 0L;

        for (var index = 0; index < BLOCK; index++) {
            sum += index >= CHECKSUM_AT && index < CHECKSUM_AT + CHECKSUM_LENGTH
                   ? ' '
                   : header[index] & 0xff;
        }

        return sum;
    }

    private static int octal(byte[] header, int at, int length) {
        return Integer.parseInt(text(header, at, length).strip(), 8);
    }

    private static String text(byte[] header, int at, int length) {
        var end = at;

        while (end < at + length && header[end] != 0) {
            end++;
        }

        return new String(header, at, end - at, StandardCharsets.US_ASCII);
    }

    private static boolean zeros(byte[] bytes, int at) {
        for (var index = at; index < at + BLOCK; index++) {
            if (bytes[index] != 0) {
                return false;
            }
        }

        return true;
    }
}
