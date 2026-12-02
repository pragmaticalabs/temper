package org.pragmatica.temper.v2.protocol.verdict;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// No VR1 rule matches a record (C-V1: `PASSED` is never a fall-through): a protocol error, CLI exit 32.
public record NoRuleMatches(TicketId ticket, String message) implements Cause {
    private static final Fn1<NoRuleMatches, TicketId> FACTORY = Causes.forOneValue("No verdict rule matches the record of ticket %s",
                                                                                   NoRuleMatches::new);

    public static NoRuleMatches noRuleMatches(TicketId ticket) {
        return FACTORY.apply(ticket);
    }
}
