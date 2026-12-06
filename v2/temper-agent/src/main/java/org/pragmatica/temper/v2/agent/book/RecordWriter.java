package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// Publishes `tickets/<id>/record.json` with exactly the bytes it is given: written to a sibling, synced to disk, then linked onto
/// the name, once, and the directory synced (design 1155, IB4); only then is the record marked durable (`BookPaths.DURABLE`). A
/// record that is already there is never replaced (the agent never re-seals).
public interface RecordWriter {
    /// Writes the record once and, only after the file force and the directory sync both succeeded, marks it durable.
    Result<Unit> write(TicketId id, RecordBytes bytes);
    /// For a record that is there but not marked: forces the file again and syncs the directory again (a sync that failed is not
    /// assumed to be retryable by looking), and only then marks it durable. The result is the hash of the bytes forced.
    Result<String> confirm(TicketId id);
}
