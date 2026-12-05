package org.pragmatica.temper.v2.agent.unit;

import java.time.Clock;
import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.book.UnitIdentities;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.Loaded;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The ended-unit sweep (N3 a, C-SSTART-SPLIT): one pass per poll over the tickets whose unit was started (`unit.json`), each read once
/// through the job uid's manager (`UnitStatus`). A unit that has ended (`ExitTable`: an exit, or a unit that is not loaded or failed
/// before its main ran, IB2 "grant.json, not sealed, no unit: seal lost") is sealed and released by `Sealer` (design AD5 "Seal, then
/// release": the stop and `reset-failed` follow the durable record). A unit that has not ended is left alone: `NotEnded` is ExitTable's
/// only value for it, the answer "not yet", never a failure (design-out, nothing is absorbed).
///
/// `AlreadySealed` is DONE, not an error (the poll before this one sealed it): the record is durable, so nothing is written, and the
/// unit is released again only when it is still loaded (a stop that failed after the record was durable is retried by the next poll,
/// `Sealer.release`; a unit that is gone needs no stop). MARKED GUESSES: `cancelRequested` is false (a cancel revokes the job and never
/// seals it, `HostExtras`); `submittedAt` is the unit's own start, else this clock (the offer carries no submission time and the
/// controller reads none back from the record); `epoch` is the epoch the agent owns now (a ticket of an older epoch was discarded when
/// this one was adopted).
public record SealSweep(TicketStore tickets,
                        UnitIdentities identities,
                        CommandRunner runner,
                        UnitManager manager,
                        Sealer sealer,
                        String host,
                        String agentVersion,
                        Clock clock) {
    public SealSweep(TicketStore tickets,
                     UnitIdentities identities,
                     CommandRunner runner,
                     UnitManager manager,
                     Sealer sealer,
                     String host,
                     String agentVersion,
                     Clock clock) {
        this.tickets = tickets;
        this.identities = identities;
        this.runner = runner;
        this.manager = manager;
        this.sealer = sealer;
        this.host = host;
        this.agentVersion = agentVersion;
        this.clock = clock;
        Components.nonNull(this);
    }

    public static SealSweep sealSweep(TicketStore tickets,
                                      UnitIdentities identities,
                                      CommandRunner runner,
                                      UnitManager manager,
                                      Sealer sealer,
                                      String host,
                                      String agentVersion,
                                      Clock clock) {
        return new SealSweep(tickets, identities, runner, manager, sealer, host, agentVersion, clock);
    }

    /// One pass: every started ticket's unit is read, and an ended one is sealed. A failure ends the pass; the next poll runs it again.
    public Result<Unit> sweep(long epoch) {
        return tickets.tickets()
                      .flatMap(ids -> sequence(ids,
                                               id -> started(id, epoch)));
    }

    private Result<Unit> started(TicketId id, long epoch) {
        return identities.find(id)
                         .flatMap(found -> found.isPresent()
                                           ? read(id, epoch)
                                           : success(unit()));
    }

    private Result<Unit> read(TicketId id, long epoch) {
        return UnitStatus.read(runner,
                               manager,
                               UnitStatus.unitName(id.value()))
                         .flatMap(status -> ended(id, epoch, status));
    }

    private Result<Unit> ended(TicketId id, long epoch, UnitStatus status) {
        return ExitTable.exit(status).fold(SealSweep::notYet, exit -> sealed(id, epoch, status));
    }

    private static Result<Unit> notYet(Cause cause) {
        return cause instanceof UnitError.NotEnded
               ? success(unit())
               : cause.result();
    }

    private Result<Unit> sealed(TicketId id, long epoch, UnitStatus status) {
        return job(id, epoch, status).flatMap(sealer::seal)
                  .fold(cause -> afterRefusal(cause, id, status),
                        done -> success(unit()));
    }

    private Result<Unit> afterRefusal(Cause cause, TicketId id, UnitStatus status) {
        return cause instanceof UnitError.AlreadySealed
               ? released(id, status)
               : cause.result();
    }

    private Result<Unit> released(TicketId id, UnitStatus status) {
        return status instanceof Loaded
               ? sealer.release(id)
               : success(unit());
    }

    private Result<SealJob> job(TicketId id, long epoch, UnitStatus status) {
        return Result.all(tickets.accept(id),
                          submittedAt(status))
                     .map((accept, submitted) -> jobOf(id,
                                                       epoch,
                                                       submitted,
                                                       accept.flatMap(AcceptRecord::spec)));
    }

    private SealJob jobOf(TicketId id, long epoch, UtcInstant submittedAt, Option<Spec> spec) {
        return SealJob.sealJob(RecordBuilder.recordBuilder(id, host, epoch, agentVersion, submittedAt, spec, false),
                               spec.map(stated -> stated.net() == NetMode.ISOLATED).or(false));
    }

    private Result<UtcInstant> submittedAt(UnitStatus status) {
        return startedAt(status).map(Result::success)
                        .or(() -> UtcInstant.utcInstant(clock.instant()));
    }

    private static Option<UtcInstant> startedAt(UnitStatus status) {
        return status instanceof Loaded loaded
               ? loaded.execMainStart()
               : none();
    }

    private static Result<Unit> sequence(List<TicketId> items, Fn1<Result<Unit>, TicketId> step) {
        return items.stream()
                    .reduce(success(unit()),
                            (done, item) -> done.flatMap(finished -> step.apply(item)),
                            (left, right) -> left);
    }
}
