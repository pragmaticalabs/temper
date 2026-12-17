package org.pragmatica.temper.v2.protocol.record;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// Why the controller answers `409` to `PUT /agent/v1/records/<id>` when the answer is worth telling apart (#453): the controller writes the wire name as the problem `detail` of the `409`, the agent reads it back.
/// `not-stated`: the poll has not stated the record's hash yet (the order PUT, then poll), so the next poll heals it. `ticket-sealed`: the ticket is already sealed (`LOST(host-unsealed)`, a cancel, a verdict),
/// so no record is taken for it, now or later. Any other `409` names neither: its `detail` is a text that is no wire name, and the agent reads it as it read every `409` before this type.
public enum ConflictReason implements WireName {
    NOT_STATED("not-stated"),
    TICKET_SEALED("ticket-sealed");
    private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("Unknown conflict reason: %s");
    private final String text;
    ConflictReason(String text) {
        this.text = text;
    }
    @Override
    public String text() {
        return text;
    }
    public static Result<ConflictReason> conflictReason(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
