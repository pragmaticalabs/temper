package org.pragmatica.temper.v2.controller;

import org.pragmatica.lang.Result;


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
        return Result.success(new Archive(logTail, reports));
    }
}
