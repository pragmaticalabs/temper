package org.pragmatica.temper.v2.protocol.record;

import java.security.SecureRandom;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// A ticket id: the key of a record (VR1, IB4), of a mutate row's ticket and of a `ticket:<id>` wait subject. Design :353: 12
/// characters of `[0-9a-z]`, with no `-` (in a slice name it means nesting) and no `.` (`a.service` would name another unit type).
/// Exactly 12, as the design says (lead ruling C-V211, item 7).
public record TicketId(String value) {
    private static final int LENGTH = 12;
    private static final String ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyz";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern FORMAT = Pattern.compile("^[0-9a-z]{" + LENGTH + "}$");
    private static final Fn1<Cause, String> NOT_A_TICKET_ID = Causes.forOneValue("Not a ticket id: %s");

    /// Every way in is checked by the type itself: the canonical constructor refuses what `ticketId` refuses. A constructor
    /// has no failure channel but an exception; the JSON read turns it into a typed failure.
    public TicketId(String value) {
        value = checked(value).unwrap();
        this.value = value;
        Components.nonNull(this);
    }

    /// The id of a new ticket (C-V211-MINT): 12 symbols of `[0-9a-z]`, each drawn uniformly from `SecureRandom`, so 36^12 (about
    /// 62 bits) ids. A UUID cannot be the id: its 36 characters carry `-`, which the format refuses. Cannot fail: every draw
    /// is inside the format. A repeated id is not retried here: the `tickets` primary key refuses the second submit, and the
    /// chance of that is the birthday bound of 62 bits (about 2^31 tickets for an even chance).
    public static TicketId fresh() {
        return new TicketId(RANDOM.ints(LENGTH,
                                        0,
                                        ALPHABET.length())
                                  .mapToObj(TicketId::symbol)
                                  .collect(Collectors.joining()));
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

    private static String symbol(int index) {
        return ALPHABET.substring(index, index + 1);
    }

    public String text() {
        return value;
    }
}
