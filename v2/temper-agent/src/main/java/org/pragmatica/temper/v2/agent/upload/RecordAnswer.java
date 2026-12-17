package org.pragmatica.temper.v2.agent.upload;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.ConflictReason;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// The controller's answer to the record PUT: its status and, for a `409`, the reason it names (#453). A `409` that names none (an older controller, or a refusal with no wire name) is `none`.
public record RecordAnswer(int status, Option<ConflictReason> reason) {
    public RecordAnswer(int status, Option<ConflictReason> reason) {
        this.status = status;
        this.reason = reason;
        Components.nonNull(this);
    }

    /// An answer that names no reason.
    public static RecordAnswer recordAnswer(int status) {
        return new RecordAnswer(status, none());
    }

    /// An answer of `status` that names `reason`, if it names one.
    public static RecordAnswer recordAnswer(int status, Option<ConflictReason> reason) {
        return new RecordAnswer(status, reason);
    }

    /// A `409` that names `reason`.
    public static RecordAnswer conflicted(ConflictReason reason) {
        return new RecordAnswer(409, some(reason));
    }
}
