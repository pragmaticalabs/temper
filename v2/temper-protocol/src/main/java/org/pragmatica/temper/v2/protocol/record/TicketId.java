package org.pragmatica.temper.v2.protocol.record;

import java.util.regex.Pattern;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/// A ticket id: the key of a record (VR1, IB4), of a mutate row's ticket and of a `ticket:<id>` wait subject. The design
/// fixes no format (marked guess: 1-64 characters of letters, digits, `.`, `_` and `-`, none of them leading).
public record TicketId(String value) {
    private static final Pattern FORMAT = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$");
    private static final Fn1<Cause, String> NOT_A_TICKET_ID = Causes.forOneValue("Not a ticket id: %s");

    public static Result<TicketId> ticketId(String raw) {
        return Verify.ensure(raw,
                             Verify.Is::matches,
                             FORMAT,
                             NOT_A_TICKET_ID)
                     .map(TicketId::new);
    }

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static TicketId fromWire(String raw) {
        return ticketId(raw).unwrap();
    }

    @JsonValue
    public String text() {
        return value;
    }
}
