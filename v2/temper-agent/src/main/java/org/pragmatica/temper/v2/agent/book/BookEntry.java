package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// One unsealed job in the book: its id, the `seq` of the offer its `accept.json` records (`none` when only a `grant.json` is
/// read: the grant states `b`, not the offer's `seq`), and the budget `b` its `accept.json` or `grant.json` states. `running` is
/// true when the ticket has a grant, so its unit has a cgroup that the residue subtracts. `slot` is the mark of its `accept.json`
/// (temper#624); a grant states none, so a grant-only entry is an ordinary job, which books more and never less.
public record BookEntry(TicketId id, Option<Long> seq, long budget, boolean running, boolean slot) {
    private static final Cause NON_POSITIVE = Causes.cause("A job book entry states a budget above zero");

    public BookEntry(TicketId id, Option<Long> seq, long budget, boolean running, boolean slot) {
        this.id = id;
        this.seq = seq;
        this.budget = budget;
        this.running = running;
        this.slot = slot;
        Components.nonNull(this);
    }

    /// The cgroup of the entry's unit, once it runs (`AgentCgroup.jobCgroup`).
    public String cgroup(AgentCgroup agent) {
        return agent.jobCgroup(id);
    }

    /// Whether the entry is the accept of offer `(id, offered)`: a grant-only entry names no `seq`, so it is none.
    public boolean acceptsOffer(long offered) {
        return seq.map(stated -> stated == offered)
                  .or(false);
    }

    public static Result<BookEntry> bookEntry(TicketId id, Option<Long> seq, long budget, boolean running) {
        return Verify.ensure(budget, Verify.Is::positive, NON_POSITIVE).map(stated -> new BookEntry(id,
                                                                                                    seq,
                                                                                                    stated,
                                                                                                    running,
                                                                                                    false));
    }

    /// The same entry with the small slot's mark, or without it.
    public BookEntry inSlot(boolean marked) {
        return new BookEntry(id, seq, budget, running, marked);
    }
}
