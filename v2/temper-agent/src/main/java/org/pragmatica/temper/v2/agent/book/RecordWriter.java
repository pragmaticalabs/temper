package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// Publishes `tickets/<id>/record.json` with exactly the bytes it is given: written to a sibling, synced to disk, then renamed
/// onto the name, once (design 1155, IB4). A record that is already there is never replaced (the agent never re-seals), and a
/// failure at any step leaves no `record.json`.
public interface RecordWriter {
    Result<Unit> write(TicketId id, RecordBytes bytes);
}
