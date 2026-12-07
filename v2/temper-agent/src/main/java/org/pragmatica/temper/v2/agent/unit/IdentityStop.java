package org.pragmatica.temper.v2.agent.unit;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.UnitIdentities;
import org.pragmatica.temper.v2.agent.book.UnitIdentity;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.Loaded;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.NotLoaded;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The one stop of a job unit (cancel, deadline, release; design `agent-stop`, S2:AgentStaleUnitRecordTest): the agent stops only a
/// unit it started. It reads the identity recorded at start (`unit.json`), reads the unit ONCE (name, `FragmentPath` and
/// `InvocationID` come from the same `show`, so they are one instant), and only when all three equal the record runs
/// `systemctl --user stop`, then `reset-failed` (D801). Anything else stops nothing: no recorded identity, an identity or a status
/// that cannot be read, a status of another `FragmentPath` or `InvocationID` (another v2 job's unit, a later run of the name) is a
/// typed refusal. A unit that is not loaded is already released: success, with nothing to stop (the seam's idempotence).
///
/// MARKED GUESS: with `CollectMode=inactive` a stopped unit is collected, so `reset-failed` of it may exit non-zero ("not loaded");
/// a non-zero `reset-failed` is accepted when a fresh read shows the unit gone, and is a failure when the unit is still there.
///
/// The manager the unit lives under is a parameter (`UnitManager`): the read, the stop and the `reset-failed` all address it, none
/// assumes the agent's own.
public record IdentityStop(CommandRunner runner, UnitManager manager, UnitIdentities identities) implements UnitStop {
    public IdentityStop(CommandRunner runner, UnitManager manager, UnitIdentities identities) {
        this.runner = runner;
        this.manager = manager;
        this.identities = identities;
        Components.nonNull(this);
    }

    public static IdentityStop identityStop(CommandRunner runner, UnitManager manager, UnitIdentities identities) {
        return new IdentityStop(runner, manager, identities);
    }

    @Override
    public Result<Unit> stop(TicketId id) {
        return identities.find(id)
                         .flatMap(found -> found.map(identity -> checked(id, identity))
                                                .or(UnitError.NoIdentity.noIdentity(id.value()).result()));
    }

    private Result<Unit> checked(TicketId id, UnitIdentity identity) {
        return UnitStatus.read(runner,
                               manager,
                               UnitStatus.unitName(id.value()))
                         .flatMap(status -> switch (status) {
            case NotLoaded _ -> success(unit());
            case Loaded live -> matching(identity, live).flatMap(matched -> stopped(live.unit()));
        });
    }

    private static Result<Unit> matching(UnitIdentity identity, Loaded live) {
        return identity.name()
                       .equals(live.unit()) && identity.fragmentPath()
                                                       .equals(live.fragmentPath()) && identity.invocationId()
                                                                                               .equals(live.invocationId())
               ? success(unit())
               : UnitError.IdentityMismatch.identityMismatch(live.unit(),
                                                             describe(identity, live))
                                           .result();
    }

    private static String describe(UnitIdentity identity, Loaded live) {
        return "recorded " + identity.name()
             + " " + identity.fragmentPath()
             + " " + identity.invocationId()
             + ", live " + live.unit()
             + " " + live.fragmentPath()
             + " " + live.invocationId();
    }

    private Result<Unit> stopped(String name) {
        return command(manager.command("systemctl", List.of("stop", name))).flatMap(done -> reset(name,
                                                                                                  manager.command("systemctl",
                                                                                                                  List.of("reset-failed",
                                                                                                                          name))));
    }

    private Result<Unit> command(List<String> argv) {
        return runner.run(argv,
                          manager.environment())
                     .flatMap(output -> output.stdout(argv))
                     .map(text -> unit());
    }

    private Result<Unit> reset(String name, List<String> argv) {
        return runner.run(argv,
                          manager.environment())
                     .flatMap(output -> output.exit() == 0
                                        ? success(unit())
                                        : unlessGone(name, argv, output));
    }

    private Result<Unit> unlessGone(String name, List<String> argv, CommandOutput output) {
        return gone(name).flatMap(absent -> absent
                                            ? success(unit())
                                            : output.stdout(argv)
                                                    .map(text -> unit()));
    }

    private Result<Boolean> gone(String name) {
        return UnitStatus.read(runner, manager, name).map(status -> status instanceof NotLoaded);
    }
}
