package org.pragmatica.temper.v2.agent.adapter;

import java.util.function.Consumer;
import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.Cancellation;
import org.pragmatica.temper.v2.agent.entry.AgentError;
import org.pragmatica.temper.v2.agent.entry.AnswerExtras;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The answer's statements that are not IB1's offers, `running[]` and `revoked[]`. `cancels[]` is carried out: a cancelled job is
/// recorded as cancelled and revoked (`Cancellation`, `Revocation`: its unit stopped, its grant and accept dropped), every id attempted, and a failure is that ticket's local alarm (C-POLL-ISOLATE) while the poll goes on. `acks[]`, `H_ctl_override`, `desired_agent` and `alarms` belong to the window, the drift
/// guard and the self-update, which are not wired: they are fail-closed stand-ins that succeed when the answer states none of them
/// and FAIL "pending <names>" when it states one, so a statement is never dropped quietly and `min(H, override)` is not applied.
/// The cancels go first: the stand-ins' failure does not hold back a revoke that is due.
public record HostExtras(Cancellation cancellation, Consumer<TicketAlarm> alarms) implements AnswerExtras {
    public HostExtras(Cancellation cancellation, Consumer<TicketAlarm> alarms) {
        this.cancellation = cancellation;
        this.alarms = alarms;
        Components.nonNull(this);
    }

    public static AnswerExtras hostExtras(Cancellation cancellation, Consumer<TicketAlarm> alarms) {
        return new HostExtras(cancellation, alarms);
    }

    @Override
    public Result<Unit> apply(AnswerBody answer) {
        return Result.allOf(answer.cancels().stream().map(this::cancelled).toList()).flatMap(done -> unstated(answer));
    }

    /// A cancel that cannot be carried out is that ticket's local alarm and never the poll's (C-POLL-ISOLATE); the controller states the cancel
    /// again while the ticket is still reported.
    private Result<Unit> cancelled(TicketId id) {
        return cancellation.cancel(id)
                           .onFailure(cause -> alarms.accept(TicketAlarm.ofTicket("cancel", id, cause)))
                           .fold(cause -> success(unit()),
                                 done -> success(unit()));
    }

    private static Result<Unit> unstated(AnswerBody answer) {
        var names = stated(answer);

        return names.isEmpty()
               ? success(unit())
               : AgentError.Pending.pending("answer statements (" + names + ")").result();
    }

    private static String stated(AnswerBody answer) {
        return String.join(", ",
                           Stream.of(named(!answer.acks().isEmpty(),
                                           "acks"),
                                     named(answer.hCtlOverride().isPresent(),
                                           "H_ctl_override"),
                                     named(answer.desiredAgent().isPresent(),
                                           "desired_agent"),
                                     named(!answer.alarms().isEmpty(),
                                           "alarms"))
                                 .filter(name -> !name.isEmpty())
                                 .toList());
    }

    private static String named(boolean present, String name) {
        return present
               ? name
               : "";
    }
}
