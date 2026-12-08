package org.pragmatica.temper.v2.agent.report;

import org.pragmatica.lang.Cause;
import org.pragmatica.temper.v2.protocol.check.Components;


/// Why one report file could not be counted: the file (its path as the reader opened it) and the message of the cause the read gave, which already names the file. A typed cause, so the seal
/// names the file in the summary (an `unreadable` row) by its type, never by parsing a message.
public record ReportUnreadable(String file, String message) implements Cause {
    public ReportUnreadable(String file, String message) {
        this.file = file;
        this.message = message;
        Components.nonNull(this);
    }

    public static ReportUnreadable reportUnreadable(String file, Cause origin) {
        return new ReportUnreadable(file, origin.message());
    }
}
