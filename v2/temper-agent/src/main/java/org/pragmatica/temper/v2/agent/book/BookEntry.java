package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// One unsealed job in the book: its id and the budget `b` its `accept.json` or `grant.json` states. `running` is true when
/// the ticket has a grant, so its unit has a cgroup that the residue subtracts.
public record BookEntry(TicketId id, long budget, boolean running) {
    private static final Cause NON_POSITIVE = Causes.cause("A job book entry states a budget above zero");

    public BookEntry(TicketId id, long budget, boolean running) {
        this.id = id;
        this.budget = budget;
        this.running = running;
        Components.nonNull(this);
    }

    /// The cgroup of the entry's unit, once it runs (`BookPaths.jobCgroup`).
    public String cgroup() {
        return BookPaths.jobCgroup(id);
    }

    public static Result<BookEntry> bookEntry(TicketId id, long budget, boolean running) {
        return Verify.ensure(budget, Verify.Is::positive, NON_POSITIVE).map(stated -> new BookEntry(id, stated, running));
    }
}
