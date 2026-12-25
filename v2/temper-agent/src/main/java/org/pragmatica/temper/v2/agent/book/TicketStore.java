package org.pragmatica.temper.v2.agent.book;

import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// What the job book reads of the ticket directories, already typed: the parsing of `accept.json` and `grant.json` is the
/// adapter's (`BookStores`), so the book stays free of the wire mapper. Every read ends as exactly one of read (`some` or a
/// value), proven absent (`none`, `false`) or unreadable and unparsable (a failure): a directory that cannot be seen is never
/// an empty book (C-S2-HOSTREAD).
public interface TicketStore {
    /// The ids of the ticket directories.
    Result<List<TicketId>> tickets();
    /// Whether the ticket is sealed: its record is durable (`BookPaths.DURABLE` is there), not merely present.
    Result<Boolean> sealed(TicketId id);
    /// Whether the ticket has a `record.json`, durable or not (`BookPaths.SEALED` is there).
    Result<Boolean> recorded(TicketId id);
    /// Whether the agent recorded a cancel of the ticket (`BookPaths.CANCEL` is there).
    Result<Boolean> cancelRequested(TicketId id);
    /// Whether the ticket's unit has started (`BookPaths.UNIT` is there): a grant comes first, and the source is prepared between the two.
    Result<Boolean> started(TicketId id);
    /// The instant of the ticket's grant (the window baseline's `at` in its `grant.json`), or `none` when the file is proven absent. A `grant.json` that is there and does not parse (one written by an agent of an older shape,
    /// #364 F4) is the failure `GrantUnparseable`, apart from a file that cannot be read.
    Result<Option<UtcInstant>> grantedAt(TicketId id);
    /// The ticket's `accept.json`, or `none` when the file is proven absent.
    Result<Option<AcceptRecord>> accept(TicketId id);
    /// The budget of the ticket's `grant.json`, or `none` when the file is proven absent.
    Result<Option<GrantBudget>> grant(TicketId id);

    /// A `grant.json` that is present and does not parse as this agent's `GrantRecord`: named, so the sweep can tell it from a file it cannot read.
    record GrantUnparseable(String parse, String message) implements Cause {
        public GrantUnparseable(String parse, String message) {
            this.parse = parse;
            this.message = message;
            Components.nonNull(this);
        }

        public static GrantUnparseable grantUnparseable(Cause parse) {
            return new GrantUnparseable(parse.message(),
                                        "grant.json does not parse (written by an agent of another shape): " + parse.message());
        }
    }

    /// Whether nothing in the ticket is left for the agent to do (`TicketFiles.settled`). A scan of the book skips it; the by-id reads still reach it.
    default boolean settled(TicketId id) {
        return false;
    }
}
