package org.pragmatica.temper.v2.agent.upload;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The bounded archive that goes with a record upload (design 1005): the log tail, at most 2 MiB, and the test-report XML. The
/// bound is the type's: an archive over it is never built, so an upload the controller would answer `413` is not sent.
public record RecordArchive(String logTail, String reports) {
    public static final long LOG_TAIL_LIMIT = 2L<< 20;

    public RecordArchive(String logTail, String reports) {
        this.logTail = logTail;
        this.reports = reports;
        Components.nonNull(this);
    }

    public static Result<RecordArchive> recordArchive(TicketId id, String logTail, String reports) {
        return Verify.ensure(logTail,
                             RecordArchive::withinLogTailLimit,
                             UploadError.TooLarge.tooLarge(id.value(),
                                                           "log tail",
                                                           LOG_TAIL_LIMIT + 1))
                     .map(tail -> new RecordArchive(tail, reports));
    }

    /// The bytes of both parts, as the body carries them.
    public long size() {
        return utf8Size(logTail) + utf8Size(reports);
    }

    static long utf8Size(String text) {
        return text.codePoints()
                   .mapToLong(RecordArchive::utf8Width)
                   .sum();
    }

    /// The width of one code point in UTF-8 (a lone surrogate counts as its three, so the size is never under-stated).
    private static long utf8Width(int codePoint) {
        return codePoint < 0x80
               ? 1
               : codePoint < 0x800
                 ? 2
                 : codePoint < 0x10000
                   ? 3
                   : 4;
    }

    private static boolean withinLogTailLimit(String logTail) {
        return utf8Size(logTail) <= LOG_TAIL_LIMIT;
    }

    public static RecordArchive empty() {
        return new RecordArchive("", "");
    }
}
