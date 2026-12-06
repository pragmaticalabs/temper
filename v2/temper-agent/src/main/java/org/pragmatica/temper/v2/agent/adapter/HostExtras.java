package org.pragmatica.temper.v2.agent.adapter;

import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.Cancellation;
import org.pragmatica.temper.v2.agent.entry.AgentError;
import org.pragmatica.temper.v2.agent.entry.AnswerExtras;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The answer's statements that are not IB1's offers, `running[]` and `revoked[]`. `cancels[]` is carried out: a cancelled job is
/// recorded as cancelled and revoked (`Cancellation`, `Revocation`: its unit stopped, its grant and accept dropped), every id attempted, and a failure fails the poll so the
/// controller states the cancel again. `acks[]`, `H_ctl_override`, `desired_agent` and `alarms` belong to the window, the drift
/// guard and the self-update, which are not wired: they are fail-closed stand-ins that succeed when the answer states none of them
/// and FAIL "pending <names>" when it states one, so a statement is never dropped quietly and `min(H, override)` is not applied.
/// The cancels go first: the stand-ins' failure does not hold back a revoke that is due.
public record HostExtras(Cancellation cancellation) implements AnswerExtras {
    public HostExtras(Cancellation cancellation) {
        this.cancellation = cancellation;
        Components.nonNull(this);
    }

    public static AnswerExtras hostExtras(Cancellation cancellation) {
        return new HostExtras(cancellation);
    }

    @Override
    public Result<Unit> apply(AnswerBody answer) {
        return Result.allOf(answer.cancels().stream().map(cancellation::cancel).toList()).flatMap(done -> unstated(answer));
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
