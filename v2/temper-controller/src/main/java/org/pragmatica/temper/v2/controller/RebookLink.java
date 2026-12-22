package org.pragmatica.temper.v2.controller;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The stored link of a re-book to the ticket it replaces (#538, C-T538): `of` is the original, `avoid` the host the original ran on (none for a seal the controller wrote, which keeps no host), `hard` whether that
/// host is excluded (a full disk) or only less preferred (every other class), `exhausted` whether the re-book itself sealed with a re-bookable cause, which
/// is final and opens `rebook-exhausted(<of>,<id>)`.
public record RebookLink(TicketId of, Option<HostName> avoid, boolean hard, boolean exhausted) {
    public static RebookLink rebookLink(TicketId of, Option<HostName> avoid, boolean hard, boolean exhausted) {
        return new RebookLink(of, avoid, hard, exhausted);
    }

    /// True when `host` is the one the original ran on.
    public boolean avoids(HostName host) {
        return avoid.filter(host::equals)
                    .isPresent();
    }

    /// True when `host` is the one this re-book must never run on.
    public boolean excludes(HostName host) {
        return hard && avoid.filter(host::equals)
                            .isPresent();
    }
}
