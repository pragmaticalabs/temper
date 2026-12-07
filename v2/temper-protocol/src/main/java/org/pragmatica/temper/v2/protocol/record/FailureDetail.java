package org.pragmatica.temper.v2.protocol.record;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// One failed test of the record (C-PARITY): its class and method exactly as the report spells them (`classname` and `name`), and its message (the report's `message`
/// attribute, or the first line of the failure text when it has none), cut on a line boundary to at most 1 KiB. A failure with no method name has the empty method.
public record FailureDetail(String className, String method, String message) {
    public static final int MAX_MESSAGE_BYTES = 1024;
    private static final Cause UNBOUNDED = Causes.cause("A failure detail's message is at most 1024 bytes");

    /// Every way in is bounded by the type itself; a constructor has no failure channel but an exception, and the JSON read turns it into a typed failure.
    public FailureDetail(String className, String method, String message) {
        this.className = className;
        this.method = method;
        this.message = bounded(message).unwrap();
        Components.nonNull(this);
    }

    /// The message cut to the bound, on a line boundary (`Summary.cutOnLine`).
    public static FailureDetail failureDetail(String className, String method, String message) {
        return new FailureDetail(className, method, Summary.cutOnLine(message, MAX_MESSAGE_BYTES));
    }

    private static Result<String> bounded(String message) {
        return Verify.ensure(message, Verify.Is::notNull, UNBOUNDED).filter(UNBOUNDED,
                                                                            text -> text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= MAX_MESSAGE_BYTES);
    }
}
