package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// SEAM (S2 WP8, STUB): what the production job book writes. The decisions are `HostBook`'s; the files and units are WP8's, whose
/// public signatures are not on main yet, so this is the shape this wiring needs (MARKED GUESS G7). Every step is idempotent for the
/// same `(id, seq, epoch)`.
public interface BookWriter {
    /// Writes `accept.json` for an accepted offer.
    Result<Unit> accept(AcceptRecord record);
    Result<Option<TicketId>> grant(TicketId id, long epoch, long answerSeq);
    Result<Unit> start(TicketId id);
    Result<Unit> revoke(TicketId id);
    Result<Unit> discardOlderThan(long epoch);
    Result<Unit> retire();
    /// The ended-unit sweep: seals and releases every started ticket whose unit has ended.
    Result<Unit> sealEnded(long epoch);
}
