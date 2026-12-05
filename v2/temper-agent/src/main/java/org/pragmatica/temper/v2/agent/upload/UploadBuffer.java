package org.pragmatica.temper.v2.agent.upload;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The write side of the ticket directory for the record path: the mark that the controller stored the record, and the removal of
/// the buffer's files. Reading the record and the archive is `TicketBytes`' and `TicketFiles`'.
public interface UploadBuffer {
    /// Records that the controller answered `201` or `200` for this ticket's record. A ticket directory that is not there fails.
    Result<Unit> markUploaded(TicketId id);

    /// Whether this host uploaded the ticket's record and was told it is stored; a ticket that is not there is `false`, an
    /// unreadable mark is a failure (C-S2-HOSTREAD).
    Result<Boolean> uploaded(TicketId id);

    /// Removes one file of the ticket; a file that is already gone is a success (the removal is repeatable).
    Result<Unit> remove(TicketId id, String file);
}
