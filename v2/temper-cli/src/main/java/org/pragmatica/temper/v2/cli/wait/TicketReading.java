package org.pragmatica.temper.v2.cli.wait;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// One successful read of a ticket, as the controller served it (the CLI never derives a verdict, S5:55): the served verdict
/// (absent for a ticket the controller shows no verdict for yet), the end instant of its record and the hash of that record.
public record TicketReading(Option<Verdict> verdict, Option<UtcInstant> endedAt, Option<String> recordHash) {
    public static TicketReading ticketReading(Option<Verdict> verdict,
                                              Option<UtcInstant> endedAt,
                                              Option<String> recordHash) {
        return new TicketReading(verdict, endedAt, recordHash);
    }
}
