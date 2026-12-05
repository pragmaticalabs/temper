package org.pragmatica.temper.v2.agent.adapter;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.IntStream;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.unit.Archive;
import org.pragmatica.temper.v2.protocol.record.ArchiveRef;


/// The archive's one build (delta-log-laneclose §1.1): an uncompressed POSIX (ustar) tar of two members, `log` (the log tail) and
/// `reports.xml` (the test reports), each padded to the 512-byte block and the whole closed by two zero blocks. The member names are a
/// MARKED GUESS beside the design's `log` (the design names the report member only as "the report XML"). The log is bounded here and
/// nowhere else: a log longer than `LOG_LIMIT` is cut to its last `LOG_LIMIT` bytes (the end of a build log is where it failed) and
/// never refused. The header carries a fixed mtime of 0 and no owner, so the same two inputs always make the same bytes, hence the
/// same sha256. The `ArchiveRef` is of exactly the tar's bytes.
public sealed interface ArchiveTars {
    int LOG_LIMIT = 2<< 20;
    String LOG = "log";
    String REPORTS = "reports.xml";
    int BLOCK = 512;

    static Result<Archive> archive(byte[] logTail, byte[] reports) {
        return archive(tar(cut(logTail), reports));
    }

    private static Result<Archive> archive(byte[] tar) {
        return RecordDigest.sha256(tar)
                           .flatMap(hash -> ArchiveRef.archiveRef(hash, tar.length))
                           .map(ref -> Archive.archive(tar, ref));
    }

    /// The last `LOG_LIMIT` bytes of a log; a log within the bound is whole.
    private static byte[] cut(byte[] log) {
        return log.length <= LOG_LIMIT
               ? log
               : Arrays.copyOfRange(log, log.length - LOG_LIMIT, log.length);
    }

    private static byte[] tar(byte[] log, byte[] reports) {
        return join(member(LOG, log), member(REPORTS, reports), new byte[2 * BLOCK]);
    }

    private static byte[] member(String name, byte[] data) {
        return join(header(name, data.length), Arrays.copyOf(data, blocks(data.length)));
    }

    private static int blocks(int length) {
        return (length + BLOCK - 1) / BLOCK * BLOCK;
    }

    /// The 512-byte header: the checksum is the sum of the header's bytes with the checksum field read as eight spaces.
    private static byte[] header(String name, long size) {
        var blank = bytes(fields(name, size, "        "));

        return bytes(fields(name, size, octal(sum(blank), 6) + "\0 "));
    }

    private static String fields(String name, long size, String checksum) {
        return padded(name, 100)
             + "0000644\0"
             + "0000000\0"
             + "0000000\0" + octal(size, 11)
             + "\0"
             + "00000000000\0" + checksum
             + "0" + padded("", 100)
             + "ustar\0"
             + "00" + padded("", 32) + padded("", 32)
             + "0000000\0"
             + "0000000\0" + padded("", 155) + padded("", 12);
    }

    private static String padded(String text, int width) {
        return text + "\0".repeat(width - text.length());
    }

    private static String octal(long value, int digits) {
        return String.format("%0" + digits + "o", value);
    }

    private static long sum(byte[] bytes) {
        return IntStream.range(0, bytes.length)
                        .map(at -> bytes[at] & 0xff)
                        .sum();
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] join(byte[]... parts) {
        return Arrays.stream(parts).reduce(new byte[0],
                                           (left, right) -> ByteBuffer.allocate(left.length + right.length)
                                                                      .put(left)
                                                                      .put(right)
                                                                      .array());
    }

    record unused() implements ArchiveTars {}
}
