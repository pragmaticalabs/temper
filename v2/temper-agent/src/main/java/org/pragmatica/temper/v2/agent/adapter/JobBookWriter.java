package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.JobBook;
import org.pragmatica.temper.v2.agent.book.Retirement;
import org.pragmatica.temper.v2.agent.book.Revocation;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.entry.AgentError;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// What the production job book writes today. `revoke` (`Revocation`) and `retire` (`Retirement`) are real: a revoked job leaves
/// the book and its unit, a retired host revokes every job of its book (the same rule). The writes that start a job (`accept.json`,
/// `grant.json`, the unit) are S2 WP8's; until it merges they FAIL naming what they wait for, never answer yes: an offer the agent accepts ends its poll and
/// the controller offers it again. `grant` is `none` only for an id that has no `accept.json` (IB2 handles that id), and
/// `discardOlderThan` succeeds only on a book with nothing in it to discard (the book: a ticket with an `accept.json` or a `grant.json`, not
/// sealed; the directories a revoked job leaves behind are not in it).
public record JobBookWriter(TicketStore tickets, Revocation revocation, Retirement retirement) implements BookWriter {
    public JobBookWriter(TicketStore tickets, Revocation revocation, Retirement retirement) {
        this.tickets = tickets;
        this.revocation = revocation;
        this.retirement = retirement;
        Components.nonNull(this);
    }

    public static JobBookWriter jobBookWriter(TicketStore tickets, Revocation revocation, Retirement retirement) {
        return new JobBookWriter(tickets, revocation, retirement);
    }

    @Override
    public Result<Unit> accept(AcceptRecord record) {
        return AgentError.Pending.pending("job book writer (accept, S2 WP8)").result();
    }

    @Override
    public Result<Option<TicketId>> grant(TicketId id, long epoch, long answerSeq) {
        return tickets.accept(id)
                      .flatMap(held -> held.isPresent()
                                       ? AgentError.Pending.pending("job book writer (grant, S2 WP8)").<Option<TicketId>> result()
                                       : success(Option.<TicketId> none()));
    }

    @Override
    public Result<Unit> start(TicketId id) {
        return AgentError.Pending.pending("job book writer (start, S2 WP8)").result();
    }

    @Override
    public Result<Unit> revoke(TicketId id) {
        return revocation.revoke(id);
    }

    @Override
    public Result<Unit> discardOlderThan(long epoch) {
        return JobBook.jobBook(tickets).flatMap(held -> held.entries()
                                                            .isEmpty()
                                                        ? success(unit())
                                                        : AgentError.Pending.pending("job book writer (discard of older epochs, S2 WP8)").<Unit> result());
    }

    @Override
    public Result<Unit> retire() {
        return retirement.retire();
    }
}
