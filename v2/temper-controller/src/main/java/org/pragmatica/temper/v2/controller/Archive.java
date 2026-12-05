package org.pragmatica.temper.v2.controller;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.controller.ControllerError.ArchiveTooLarge;


/// C-S3-ARCHIVE, the bounded archive a record upload carries beside the record (design 5.1): the log tail and the test-report XML.
/// The controller enforces the bounds itself, whatever the agent sends: the log tail is at most [#LOG_TAIL_LIMIT] bytes (UTF-8) and
/// the whole body, record and archive together, at most [#TOTAL_LIMIT] bytes. An upload over either bound is [ArchiveTooLarge] and
/// the caller stores nothing of it.
public record Archive(String logTail, String reports) {
    /// Design 5.1: log tail up to 2 MiB.
    public static final long LOG_TAIL_LIMIT = 2L<< 20;
    /// Design 5.1, T4: record and archive up to 16 MiB together.
    public static final long TOTAL_LIMIT = 16L<< 20;

    /// `bodyBytes` is the size of the upload as received (record and archive together).
    public static Result<Archive> archive(long bodyBytes, String logTail, String reports) {
        return within(bytes(logTail),
                      "log tail",
                      LOG_TAIL_LIMIT).flatMap(_ -> within(bodyBytes, "record and archive", TOTAL_LIMIT))
                     .map(_ -> new Archive(logTail, reports));
    }

    private static Result<Long> within(long size, String part, long limit) {
        return Verify.ensure(size,
                             Verify.Is::lessThanOrEqualTo,
                             limit,
                             bytes -> ArchiveTooLarge.archiveTooLarge(part, bytes, limit));
    }

    /// The UTF-8 size of `text`, counted here (the domain package takes no I/O import). A lone surrogate counts one byte,
    /// as `String#getBytes` writes it (`?`).
    private static long bytes(String text) {
        return text.codePoints()
                   .mapToLong(Archive::utf8Size)
                   .sum();
    }

    private static long utf8Size(int codePoint) {
        return codePoint < 0x80
               ? 1
               : sizeAbove(codePoint);
    }

    private static long sizeAbove(int codePoint) {
        return codePoint < 0x800
               ? 2
               : sizeAboveTwo(codePoint);
    }

    private static long sizeAboveTwo(int codePoint) {
        return Character.isSurrogate((char) codePoint) && codePoint < 0x10000
               ? 1
               : codePoint < 0x10000
                 ? 3
                 : 4;
    }
}
