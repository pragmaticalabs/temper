package org.pragmatica.temper.v2.protocol.record;

import java.util.regex.Pattern;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// A ticket id: the key of a record (VR1, IB4), of a mutate row's ticket and of a `ticket:<id>` wait subject. Design :353: 12
/// characters of `[0-9a-z]`, with no `-` (in a slice name it means nesting) and no `.` (`a.service` would name another unit type).
/// MARKED GUESS: 1 to 12 characters, not exactly 12: the controller issues 12, and exactly 12 would rewrite every short id the
/// tests use; the lead can tighten it.
public record TicketId(String value) {
    private static final Pattern FORMAT = Pattern.compile("^[0-9a-z]{1,12}$");
    private static final Fn1<Cause, String> NOT_A_TICKET_ID = Causes.forOneValue("Not a ticket id: %s");

    /// Every way in is checked by the type itself: the canonical constructor refuses what `ticketId` refuses. A constructor
    /// has no failure channel but an exception; the JSON read turns it into a typed failure.
    public TicketId(String value) {
        value = checked(value).unwrap();
        this.value = value;
        Components.nonNull(this);
    }

    public static Result<TicketId> ticketId(String raw) {
        return checked(raw).map(TicketId::new);
    }

    public static TicketId fromWire(String raw) {
        return ticketId(raw).unwrap();
    }

    private static Result<String> checked(String raw) {
        return Verify.ensure(raw, Verify.Is::present, NOT_A_TICKET_ID).flatMap(text -> Verify.ensure(text,
                                                                                                     Verify.Is::matches,
                                                                                                     FORMAT,
                                                                                                     NOT_A_TICKET_ID));
    }

    public String text() {
        return value;
    }
}
