package org.pragmatica.temper.v2.cli.wait;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// One successful read of a ticket, as the controller served it (the CLI never derives a verdict, S5:55): the served verdict
/// (absent for a ticket the controller shows no verdict for yet), the end instant of its record and the hash of that record, and the id of the re-book that answered when the ticket was re-booked (#538).
public record TicketReading(Option<Verdict> verdict,
                            Option<UtcInstant> endedAt,
                            Option<String> recordHash,
                            Option<String> rebookedAs,
                            boolean unreadable) {
    public static TicketReading ticketReading(Option<Verdict> verdict,
                                              Option<UtcInstant> endedAt,
                                              Option<String> recordHash) {
        return new TicketReading(verdict, endedAt, recordHash, Option.none(), false);
    }

    /// A reading served by a re-book (#538): `rebookedAs` is the re-book's id, the controller having followed the asked ticket to it.
    public static TicketReading ticketReading(Option<Verdict> verdict,
                                              Option<UtcInstant> endedAt,
                                              Option<String> recordHash,
                                              Option<String> rebookedAs) {
        return new TicketReading(verdict, endedAt, recordHash, rebookedAs, false);
    }

    /// The controller cannot decode the ticket's row (#556): there is no verdict, and none will come from a later read.
    public static TicketReading unreadableTicket() {
        return new TicketReading(Option.none(), Option.none(), Option.none(), Option.none(), true);
    }
}
