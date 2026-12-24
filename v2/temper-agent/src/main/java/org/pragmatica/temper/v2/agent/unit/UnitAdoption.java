package org.pragmatica.temper.v2.agent.unit;

import java.time.temporal.ChronoUnit;
import java.util.List;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.UnitIdentities;
import org.pragmatica.temper.v2.agent.book.UnitIdentity;
import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.UnitProperties;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.Loaded;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.NotLoaded;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Result.success;


/// Picks up a unit the agent started and has no `unit.json` for (temper#568): the agent was killed between `systemd-run` and the write,
/// or the read after `systemd-run` failed. The unit is read ONCE by its name. Not loaded: `none`. Loaded: it is adopted, its identity
/// recorded (write-once, and compared by every later stop and seal), only if its `Environment` has `TEMPER_TICKET` of this ticket,
/// its main process did not start before the ticket's grant, and, while it has not ended, its `ControlGroup` is the job's cgroup (an
/// ended unit reports an empty one). A loaded unit that fails a check is the failure `NotAdopted`: nothing is recorded, nothing is
/// stopped, and the caller starts and prepares nothing.
///
/// A ticket id is granted at most once on a host, so the name and the variable identify the grant. MARKED GUESSES: a unit with no main
/// start time (it failed before its process ran) is refused; the start time and the grant compare to the second, the precision
/// `systemctl` prints.
///
/// Design-out: a pick-up that throws (an `Error` too) is the failure `AdoptionBroke` of its ticket. Unguarded it would end the agent before
/// its first poll, and again at every restart while the unit stays loaded. The guard is here, not in the caller, because the start of the
/// agent and every later poll ask the same question of the same unit.
public record UnitAdoption(CommandRunner runner,
                           UnitManager manager,
                           UnitIdentities identities,
                           AgentCgroup agent,
                           Fn1<Result<Option<UtcInstant>>, TicketId> grantedAt) {
    public UnitAdoption(CommandRunner runner,
                        UnitManager manager,
                        UnitIdentities identities,
                        AgentCgroup agent,
                        Fn1<Result<Option<UtcInstant>>, TicketId> grantedAt) {
        this.runner = runner;
        this.manager = manager;
        this.identities = identities;
        this.agent = agent;
        this.grantedAt = grantedAt;
        Components.nonNull(this);
    }

    public static UnitAdoption unitAdoption(CommandRunner runner,
                                            UnitManager manager,
                                            UnitIdentities identities,
                                            AgentCgroup agent,
                                            Fn1<Result<Option<UtcInstant>>, TicketId> grantedAt) {
        return new UnitAdoption(runner, manager, identities, agent, grantedAt);
    }

    /// The recorded identity of the ticket's unit, else that of the loaded unit of its name, recorded now; `none` when there is neither.
    public Result<Option<UnitIdentity>> adopt(TicketId id) {
        try {
            return recordedOrRead(id);
        } catch (Throwable thrown) {
            return UnitError.AdoptionBroke.adoptionBroke(id.value(),
                                                         thrown.toString())
                                          .result();
        }
    }

    private Result<Option<UnitIdentity>> recordedOrRead(TicketId id) {
        return identities.find(id)
                         .flatMap(found -> found.isPresent()
                                           ? success(found)
                                           : read(id));
    }

    private Result<Option<UnitIdentity>> read(TicketId id) {
        var unit = UnitStatus.unitName(id.value());
        var command = manager.command("systemctl",
                                      List.of("show",
                                              "--timestamp=utc",
                                              "--property=" + String.join(",", UnitStatus.PROPERTIES) + ",Environment",
                                              unit));

        return runner.run(command,
                          manager.environment())
                     .flatMap(output -> output.stdout(command))
                     .flatMap(UnitProperties::unitProperties)
                     .flatMap(properties -> judged(id, unit, properties));
    }

    private Result<Option<UnitIdentity>> judged(TicketId id, String unit, UnitProperties properties) {
        return UnitStatus.unitStatus(unit, properties).flatMap(status -> switch (status) {
            case NotLoaded _ -> success(none());
            case Loaded live -> adopted(id, live, properties).map(Option::some);
        });
    }

    private Result<UnitIdentity> adopted(TicketId id, Loaded live, UnitProperties properties) {
        return properties.plainItems("Environment")
                         .flatMap(environment -> ofTicket(id, live, environment))
                         .flatMap(checked -> grantedAt.apply(id))
                         .flatMap(granted -> sinceGrant(live, granted))
                         .flatMap(checked -> placed(id, live))
                         .flatMap(checked -> recorded(id, live));
    }

    private static Result<Loaded> ofTicket(TicketId id, Loaded live, List<String> environment) {
        return environment.contains("TEMPER_TICKET=" + id.text())
               ? success(live)
               : refused(live, "its environment does not name ticket " + id.value());
    }

    private static Result<Loaded> sinceGrant(Loaded live, Option<UtcInstant> granted) {
        return Option.all(live.execMainStart(),
                          granted)
                     .map((started, at) -> !started.value()
                                                   .isBefore(at.value().truncatedTo(ChronoUnit.SECONDS)))
                     .filter(since -> since)
                     .map(since -> success(live))
                     .or(() -> refused(live, "it has no start at or after the ticket's grant"));
    }

    /// An ended unit has no control group to check; a running one is in the job's cgroup or is refused.
    private Result<Loaded> placed(TicketId id, Loaded live) {
        return live.execMainExit()
                   .isPresent() || "failed".equals(live.activeState()) || ("/" + agent.jobCgroup(id)).equals(live.controlGroup())
               ? success(live)
               : refused(live,
                         "expected control group /" + agent.jobCgroup(id)
                        + ", the kernel says '" + live.controlGroup()
                        + "'");
    }

    private Result<UnitIdentity> recorded(TicketId id, Loaded live) {
        return UnitIdentity.unitIdentity(live.unit(),
                                         live.fragmentPath(),
                                         live.invocationId())
                           .flatMap(identity -> identities.record(id, identity)
                                                          .map(written -> identity));
    }

    private static Result<Loaded> refused(Loaded live, String reason) {
        return UnitError.NotAdopted.notAdopted(live.unit(),
                                               reason)
                                   .result();
    }
}
