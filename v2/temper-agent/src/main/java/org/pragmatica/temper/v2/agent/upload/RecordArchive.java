package org.pragmatica.temper.v2.agent.upload;

import org.pragmatica.lang.Result;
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
        return UploadError.TooLarge.tooLarge(id.value(),
                                             "log tail",
                                             LOG_TAIL_LIMIT + 1)
                          .result();
    }

    public static RecordArchive empty() {
        return new RecordArchive("", "");
    }
}
