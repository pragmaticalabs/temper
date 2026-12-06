package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The identity of each ticket's started unit (`unit.json`): recorded once at start, read by every stop. The read ends as exactly
/// one of read (`some`), proven absent (`none`) or unreadable (a failure); an unreadable identity never reads as an absent one.
public interface UnitIdentities {
    /// The identity recorded for the ticket, or `none` when its `unit.json` is proven absent.
    Result<Option<UnitIdentity>> find(TicketId id);
    /// Records the identity, once: a ticket that already has one is refused and its first identity stays as it was.
    Result<Unit> record(TicketId id, UnitIdentity identity);
}
