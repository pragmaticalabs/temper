package org.pragmatica.temper.v2.controller;

import java.time.Duration;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Rebook;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;


/// #538, C-T538: the controller re-books a ticket that sealed with an infrastructure cause, once, with the same spec. The decision is a pure function of the
/// sealed row and its cause (`TicketCause.rebook`): the cause is computed when read, so it is computed here from the same record or verdict, in the
/// transaction that writes the seal. A re-book is never re-booked: a second seal with a re-bookable cause is final and `exhausted`.
public sealed interface Rebooks {
    /// The cause a ticket sealed with through its record (a host seal).
    static Result<TicketCause> causeOf(Ticket ticket, TicketRecord record) {
        return Reading.ofRecord(record).map(served -> served.cause()
                                                            .or(TicketCause.NONE));
    }

    /// The cause of a seal the controller wrote itself (`LOST(agent-unknown | host-retired)`); none for any other state.
    static TicketCause causeOf(Ticket ticket) {
        return ticket.state() instanceof Sealed sealed
               ? Reading.ofVerdict(ticket,
                                   sealed.verdict())
                        .cause()
                        .or(TicketCause.NONE)
               : TicketCause.NONE;
    }

    /// True when `ticket` is itself a re-book and sealed with a cause that would have re-booked: the seal is final and the operator is alarmed.
    static boolean exhausted(Ticket ticket, TicketCause cause) {
        return ticket.submission()
                     .rebook()
                     .isPresent() && cause.rebook() != Rebook.NO;
    }

    /// The submission that replaces `original`, sealed with `cause` on `ranOn`, at `now`; none when the cause never re-books or `original` is a re-book.
    static Option<Result<Submission>> replacing(Ticket original,
                                                TicketCause cause,
                                                Option<HostName> ranOn,
                                                UtcInstant now) {
        return cause.rebook() == Rebook.NO || original.submission()
                                                      .rebook()
                                                      .isPresent()
               ? Option.none()
               : Option.some(booked(original.submission(), cause.rebook() == Rebook.OTHER_HOST, ranOn, now));
    }

    private static Result<Submission> booked(Submission original,
                                             boolean hard,
                                             Option<HostName> ranOn,
                                             UtcInstant now) {
        return UtcInstant.utcInstant(now.value().plus(queueWindow(original))).map(due -> Submission.submission(TicketId.fresh(),
                                                                                                               original.spec(),
                                                                                                               original.priority(),
                                                                                                               now,
                                                                                                               due,
                                                                                                               original.budget(),
                                                                                                               original.pin(),
                                                                                                               original.source(),
                                                                                                               Option.none(),
                                                                                                               Option.some(RebookLink.rebookLink(original.id(),
                                                                                                                                                 ranOn,
                                                                                                                                                 hard,
                                                                                                                                                 false))));
    }

    /// The re-book waits as long as the original was allowed to, from its own submit time.
    private static Duration queueWindow(Submission original) {
        return Duration.between(original.submittedAt().value(),
                                original.deadline().value());
    }

    record unused() implements Rebooks {}
}
