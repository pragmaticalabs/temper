package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.seam.HostDirectory;
import org.pragmatica.temper.v2.agent.seam.HostError.Absent;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.agent.unit.UnitStarter;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// What a kill left half done that must be settled before the first poll, while the agent alone acts on its host (temper#568). First the
/// mirrors: every `<mirrors>/<owner>/<name>.git` is cleared of the locks a killed `git` left (`MirrorCare.cleared` without a worktree:
/// the half worktree of a ticket goes when that ticket is prepared again). Then the units: every ticket that is granted and not sealed
/// picks up its unit (`UnitStarter.adopt`; one with a `unit.json` is left as it is), because a cancel, a revoke and an epoch discard need
/// the identity as much as a start does.
///
/// Design-out: nothing here stops the agent. A failure is an alarm; a mirror still owed a clearing is cleared before its next `git` step
/// (`MirrorCare.settled`), and `JobStart` asks for a unit again before it begins a preparation.
public record StartRecovery(TicketStore tickets,
                            UnitStarter starter,
                            MirrorCare care,
                            HostDirectory directories,
                            Path listed,
                            Path mirrors,
                            Failures failures,
                            Consumer<TicketAlarm> alarms) {
    public StartRecovery(TicketStore tickets,
                         UnitStarter starter,
                         MirrorCare care,
                         HostDirectory directories,
                         Path listed,
                         Path mirrors,
                         Failures failures,
                         Consumer<TicketAlarm> alarms) {
        this.tickets = tickets;
        this.starter = starter;
        this.care = care;
        this.directories = directories;
        this.listed = listed;
        this.mirrors = mirrors;
        this.failures = failures;
        this.alarms = alarms;
        Components.nonNull(this);
    }

    /// `listed` is the mirrors' directory as `directories` names it, `mirrors` the same place as `git` and the care name it.
    public static StartRecovery startRecovery(TicketStore tickets,
                                              UnitStarter starter,
                                              MirrorCare care,
                                              HostDirectory directories,
                                              Path listed,
                                              Path mirrors,
                                              Failures failures,
                                              Consumer<TicketAlarm> alarms) {
        return new StartRecovery(tickets, starter, care, directories, listed, mirrors, failures, alarms);
    }

    public Unit recover() {
        under(listed).onFailure(cause -> mirrorAlarm(listed, cause))
             .onSuccess(owners -> owners.forEach(this::ownerCleared));
        tickets.tickets()
               .onFailure(cause -> alarms.accept(TicketAlarm.ofSweep(cause)))
               .onSuccess(ids -> ids.forEach(this::pickedUp));

        return unit();
    }

    /// An absent directory holds no mirror.
    private Result<List<String>> under(Path directory) {
        return directories.subdirectories(directory.toString())
                          .fold(cause -> cause instanceof Absent
                                         ? success(List.of())
                                         : cause.result(),
                                Result::success);
    }

    private Unit ownerCleared(String owner) {
        under(listed.resolve(owner)).onFailure(cause -> mirrorAlarm(listed.resolve(owner),
                                                                    cause))
             .onSuccess(names -> names.stream()
                                      .filter(name -> name.endsWith(".git"))
                                      .forEach(name -> mirrorCleared(mirrors.resolve(owner).resolve(name).normalize())));

        return unit();
    }

    private Unit mirrorCleared(Path mirror) {
        care.cleared(mirror, Option.none()).onFailure(cause -> mirrorAlarm(mirror, cause));

        return unit();
    }

    private Unit mirrorAlarm(Path mirror, Cause cause) {
        return failures.recordHost("mirror-start",
                                   "mirror " + MirrorCare.shortened(mirror)
                                  + " was not cleared at the agent's start: " + cause.message());
    }

    private Unit pickedUp(TicketId id) {
        owed(id).flatMap(owed -> owed
                                 ? starter.adopt(id)
                                          .mapToUnit()
                                 : success(unit()))
            .onFailure(cause -> alarms.accept(TicketAlarm.ofTicket("adopt", id, cause)));

        return unit();
    }

    private Result<Boolean> owed(TicketId id) {
        return Result.all(tickets.sealed(id),
                          tickets.grantedAt(id))
                     .map((sealed, granted) -> !sealed && granted.isPresent());
    }
}
