package org.pragmatica.temper.v2.agent.unit;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.UnitIdentities;
import org.pragmatica.temper.v2.agent.book.UnitIdentity;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.Loaded;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.NotLoaded;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// Starts a job unit and proves what it started. `systemd-run` returns once the unit is queued, so the argument vector is a
/// request, not proof: right after it the unit is read ONCE, its identity (name, `FragmentPath`, `InvocationID`) is written to
/// `unit.json` (write-once; a ticket that already has one is not started again and nothing is run), and its `ControlGroup` as
/// the kernel reports it must be `AgentCgroup.jobCgroup` exactly (beside the agent's own unit) (C-S4-SPLIT Q1). A unit anywhere else (`user.slice`,
/// `system.slice`, another ticket's cgroup) is stopped through the identity-checked stop, which finds the identity just recorded,
/// and the job fails with `CgroupMisplaced`; when that stop fails too, the stop's failure is the one reported, never a unit left
/// running unreported.
///
/// A crash between `systemd-run` and the write of `unit.json` leaves a unit with no identity: the stop refuses it
/// (`NoIdentity`), and the adopt of the next IB2 reads the unit and records its identity then (marked guess G8).
///
/// The manager the unit starts under is a parameter (`UnitManager`) and the read-back addresses it, never the agent's own; an argv
/// vector built for another uid's manager than the one given is refused before anything runs (a unit started under one manager
/// and read under another would be left running unreported).
public record UnitStarter(CommandRunner runner,
                          UnitManager manager,
                          UnitArgv argv,
                          UnitIdentities identities,
                          UnitStop stop,
                          AgentCgroup agent) {
    public UnitStarter(CommandRunner runner,
                       UnitManager manager,
                       UnitArgv argv,
                       UnitIdentities identities,
                       UnitStop stop,
                       AgentCgroup agent) {
        this.runner = runner;
        this.manager = manager;
        this.argv = argv;
        this.identities = identities;
        this.stop = stop;
        this.agent = agent;
        Components.nonNull(this);
    }

    public static UnitStarter unitStarter(CommandRunner runner,
                                          UnitManager manager,
                                          UnitArgv argv,
                                          UnitIdentities identities,
                                          UnitStop stop,
                                          AgentCgroup agent) {
        return new UnitStarter(runner, manager, argv, identities, stop, agent);
    }

    /// The identity of the unit of ticket `id` started with the budget, spec and source bundle (none: a sha source) the ticket's `accept.json` holds, recorded.
    public Result<UnitIdentity> start(TicketId id, long budget, Spec spec, Option<String> bundle) {
        return argv.manager()
                   .equals(manager)
               ? recordedBefore(id, budget, spec, bundle)
               : UnitError.ManagerMismatch.managerMismatch(manager.uid(),
                                                           argv.manager().uid())
                                          .result();
    }

    private Result<UnitIdentity> recordedBefore(TicketId id, long budget, Spec spec, Option<String> bundle) {
        return identities.find(id)
                         .flatMap(found -> found.isPresent()
                                           ? UnitError.AlreadyRecorded.alreadyRecorded(id.value(),
                                                                                       BookPaths.UNIT)
                                                                      .result()
                                           : launched(id, budget, spec, bundle));
    }

    private Result<UnitIdentity> launched(TicketId id, long budget, Spec spec, Option<String> bundle) {
        return argv.start(id, budget, spec, bundle)
                   .flatMap(this::ran)
                   .flatMap(done -> UnitStatus.read(runner,
                                                    manager,
                                                    UnitStatus.unitName(id.value())))
                   .flatMap(UnitStarter::loaded)
                   .flatMap(live -> identified(id, live));
    }

    private Result<Unit> ran(List<String> command) {
        return runner.run(command,
                          manager.environment())
                     .flatMap(output -> output.stdout(command))
                     .map(text -> unit());
    }

    private static Result<Loaded> loaded(UnitStatus status) {
        return switch (status) {
            case NotLoaded gone -> UnitError.NotStarted.notStarted(gone.unit()).result();
            case Loaded live -> success(live);
        };
    }

    private Result<UnitIdentity> identified(TicketId id, Loaded live) {
        return UnitIdentity.unitIdentity(live.unit(),
                                         live.fragmentPath(),
                                         live.invocationId())
                           .flatMap(identity -> identities.record(id, identity)
                                                          .map(recorded -> identity))
                           .flatMap(identity -> placed(id, live, identity));
    }

    private Result<UnitIdentity> placed(TicketId id, Loaded live, UnitIdentity identity) {
        return ("/" + agent.jobCgroup(id)).equals(live.controlGroup())
               ? success(identity)
               : stop.stop(id)
                     .flatMap(stopped -> misplaced(id, live));
    }

    private static Result<UnitIdentity> misplaced(TicketId id, Loaded live) {
        return UnitError.CgroupMisplaced.cgroupMisplaced(live.unit(),
                                                         "expected /" + agent.jobCgroup(id)
                                                        + ", the kernel says '" + live.controlGroup()
                                                        + "'")
                                        .result();
    }
}
