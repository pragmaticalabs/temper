package org.pragmatica.temper.v2.agent.upload;

import java.util.List;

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
    /// The tickets whose cleanup has begun and is not finished: the record is marked stored (`uploaded`) and the archive, the cleanup's
    /// first removal, is gone. The mark is the cleanup's last removal, so a ticket with the mark and no archive is exactly a cleanup
    /// that a stop interrupted; a ticket with both is stored and waits for its ack.
    Result<List<TicketId>> cleaning();
    /// Removes one file of the ticket; a file that is already gone is a success (the removal is repeatable).
    Result<Unit> remove(TicketId id, String file);
}
