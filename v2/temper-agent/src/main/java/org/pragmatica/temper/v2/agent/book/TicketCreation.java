package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The text-level create seam under the job book (S-START): the first write of a ticket's `accept.json` and `grant.json`, the files
/// `TicketWrites` deletes. A file is created once: either the whole text is there and durable, or the file is absent (a crash leaves
/// no half file), and a file that already exists is refused with `UnitError.AlreadyRecorded`, never overwritten. The ticket directory
/// is created with the first file.
public interface TicketCreation {
    /// Creates `file` (a name of `BookPaths`) of ticket `id` with `text`.
    Result<Unit> create(TicketId id, String file, String text);
}
