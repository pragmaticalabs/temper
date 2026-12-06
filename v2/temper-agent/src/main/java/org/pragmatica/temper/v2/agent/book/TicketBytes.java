package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The byte-level read of a ticket's file, beside the text one (`TicketFiles`): the file's bytes exactly as they are on the disk,
/// with no decoding, so a hash or a PUT of a record is of the file and not of a text read back from it (IB4, D1005: a malformed
/// byte, a BOM or a line ending must not change what is hashed). The same three-way end as the text read: read (`some`), proven
/// absent (`none`) or unreadable (a failure). The record's hash (`SealedHashes`) and RP-A's PUT of `record.json` read through it.
public interface TicketBytes extends TicketFiles {
    /// The bytes of one file of one ticket, or `none` when the file is proven absent.
    Result<Option<byte[]>> findBytes(TicketId id, String file);
}
