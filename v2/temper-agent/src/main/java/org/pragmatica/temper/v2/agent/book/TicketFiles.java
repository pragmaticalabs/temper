package org.pragmatica.temper.v2.agent.book;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The text-level seam under the job book: the agent's ticket directories and the files in them (`BookPaths` names the files;
/// `BookStores` reads their JSON into a `TicketStore`). Every read ends
/// as exactly one of read (`some`), proven absent (`none`) or unreadable (a failure): a directory that cannot be seen is never
/// an empty book (C-S2-HOSTREAD). Production reads under `~/.temper/tickets` (adapter after the WP1 fix); a unit test supplies
/// an in-memory fake.
public interface TicketFiles {
    /// The ids of the ticket directories; a directory whose name is not a ticket id is a failure.
    Result<List<TicketId>> tickets();
    /// The text of one file of one ticket, or `none` when the file is proven absent.
    Result<Option<String>> find(TicketId id, String file);
}
