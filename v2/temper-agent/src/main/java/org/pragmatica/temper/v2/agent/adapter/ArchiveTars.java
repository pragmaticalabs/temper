package org.pragmatica.temper.v2.agent.adapter;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.unit.Archive;
import org.pragmatica.temper.v2.protocol.record.ArchiveRef;
import org.pragmatica.temper.v2.protocol.record.ArchiveRef.Cut;
import org.pragmatica.temper.v2.protocol.record.RecordBound;


/// The archive's one build (delta-log-laneclose §1.1): an uncompressed POSIX (ustar) tar of two members, `log` (the log tail) and
/// `reports.xml` (the test reports), each padded to the 512-byte block and the whole closed by two zero blocks. The member names are a
/// MARKED GUESS beside the design's `log` (the design names the report member only as "the report XML"). Two bounds, both cuts and
/// never a refusal, both named in the `ArchiveRef` the record carries (`cuts`: member and bytes taken off): a log longer than
/// `LOG_LIMIT` is cut to its last `LOG_LIMIT` bytes (the end of a build log is where it failed), and a reports file that would take the
/// tar past `ARCHIVE_LIMIT` is cut to its first bytes that fit (C-V233-R2, ruled: a LOG member keeps its last bytes, a structured member
/// keeps its first; the cut names the member and the bytes, the end is the member kind's; `ARCHIVE_LIMIT` is
/// `RecordBound.STORED_LIMIT` less `RECORD_RESERVE`, the share the record's own bytes get). The
/// header carries a fixed mtime of 0 and no owner, so the same two inputs always make the same bytes, hence the same sha256. The
/// `ArchiveRef` is of exactly the tar's bytes.
public sealed interface ArchiveTars {
    int LOG_LIMIT = 2<< 20;
    /// MARKED GUESS: what a record's own bytes may take of the stored bound (a record's findings are bounded by `Summary`: a few KiB).
    long RECORD_RESERVE = 1L<< 20;
    long ARCHIVE_LIMIT = RecordBound.STORED_LIMIT - RECORD_RESERVE;
    String LOG = "log";
    String REPORTS = ArchiveRef.REPORTS;
    int BLOCK = 512;
    /// Two member headers and the two closing zero blocks: what a tar of two members costs besides their padded data.
    long FRAME = 4L * BLOCK;

    /// The log tail is the last bytes of a log of `logLength` bytes in all (the part on the disk is read from its end, never whole), so the cut the record names is exact.
    static Result<Archive> archive(byte[] logTail, long logLength, byte[] reports) {
        return archive(logTail, logLength, reports, reports.length);
    }

    /// The same for reports that were read only as far as the tar has room (`reportsRoomAfter`): `reports` is their first bytes and `reportsLength` their whole length on the disk (C-378: a document of
    /// hundreds of MiB is never read whole to be cut to what fits), so the cut the record names is exact here too.
    static Result<Archive> archive(byte[] logTail, long logLength, byte[] reports, long reportsLength) {
        var log = lastOf(logTail, LOG_LIMIT);
        var kept = firstOf(reports, reportsRoom(log.length));

        return archive(tar(log, kept), cuts(logLength - log.length, reportsLength - kept.length));
    }

    /// The most reports bytes `archive` will keep after this log tail: the read of the reports part needs no more.
    static int reportsRoomAfter(byte[] logTail) {
        return reportsRoom(lastOf(logTail, LOG_LIMIT).length);
    }

    /// The same, from the length of the whole log.
    static int reportsRoomAfter(long logLength) {
        return reportsRoom((int) Math.min(logLength, LOG_LIMIT));
    }

    private static Result<Archive> archive(byte[] tar, List<Cut> cuts) {
        return RecordDigest.sha256(tar)
                           .flatMap(hash -> ArchiveRef.archiveRef(hash, tar.length, cuts))
                           .map(ref -> Archive.archive(tar, ref));
    }

    /// The cuts that were made, the log's first; a member that lost nothing is not named.
    private static List<Cut> cuts(long logBytes, long reportsBytes) {
        return Stream.of(Cut.cut(LOG, logBytes),
                         Cut.cut(REPORTS, reportsBytes))
                     .filter(cut -> cut.bytes() > 0)
                     .toList();
    }

    /// The most reports bytes the tar can hold after the log: whole blocks, so the padded member fits the archive's share.
    private static int reportsRoom(int logBytes) {
        return (int)((ARCHIVE_LIMIT - FRAME - blocks(logBytes)) / BLOCK * BLOCK);
    }

    /// The last `limit` bytes of a log; a log within the bound is whole.
    private static byte[] lastOf(byte[] log, int limit) {
        return log.length <= limit
               ? log
               : Arrays.copyOfRange(log, log.length - limit, log.length);
    }

    /// The first `limit` bytes of a member; a member within the bound is whole.
    private static byte[] firstOf(byte[] member, int limit) {
        return member.length <= limit
               ? member
               : Arrays.copyOf(member, limit);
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
