package org.pragmatica.temper.v2.agent.unit;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.book.UnitIdentities;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.Loaded;
import org.pragmatica.temper.v2.agent.window.OwnSnapshot;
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
/// `Sealer.release`; a unit that is gone needs no stop). A ticket with no `grant.json` is not in the book (revoked, IB1 step 4) and is not
/// read: it has no baseline to seal against. A granted ticket with no `unit.json` is sealed LOST(`start-failed`) once past its run deadline. `cancelRequested` is the agent's own record of a cancel it received (`cancel.json`, written by
/// `Cancellation` before the revoke), so a cancelled job whose revoke failed after the stop seals as cancelled, not as a lost signal.
///
/// ISOLATION (C-V234-R1 item 1): the sweep is per ticket and never fails. A ticket whose read or seal fails raises a local alarm that names it
/// (`TicketAlarm`) and the sweep goes on to the next ticket; the poll's other steps (extras, `cancels[]`) never depend on the sweep. Recovery:
/// FER (degrade forward). The guarantee is that one ticket's persistent failure holds back only that ticket's record, and the mechanism is the
/// per-ticket `fold`; the failed ticket keeps its unit and its files, so the next poll reads and seals it again. Pinned by
/// `SealOfOneTicketNeverBlocksTheOthersTest`. MARKED GUESSES: `submittedAt` is the unit's own start, else this clock (the offer carries no submission time and the
/// controller reads none back from the record); `epoch` is the epoch the agent owns now (a ticket of an older epoch was discarded when
/// this one was adopted).
public record SealSweep(TicketStore tickets,
                        UnitIdentities identities,
                        CommandRunner runner,
                        UnitManager manager,
                        Sealer sealer,
                        String host,
                        String agentVersion,
                        Clock clock,
                        Preparations preparations,
                        Consumer<TicketAlarm> alarms) {
    public SealSweep(TicketStore tickets,
                     UnitIdentities identities,
                     CommandRunner runner,
                     UnitManager manager,
                     Sealer sealer,
                     String host,
                     String agentVersion,
                     Clock clock,
                     Preparations preparations,
                     Consumer<TicketAlarm> alarms) {
        this.tickets = tickets;
        this.identities = identities;
        this.runner = runner;
        this.manager = manager;
        this.sealer = sealer;
        this.host = host;
        this.agentVersion = agentVersion;
        this.clock = clock;
        this.preparations = preparations;
        this.alarms = alarms;
        Components.nonNull(this);
    }

    public static SealSweep sealSweep(TicketStore tickets,
                                      UnitIdentities identities,
                                      CommandRunner runner,
                                      UnitManager manager,
                                      Sealer sealer,
                                      String host,
                                      String agentVersion,
                                      Clock clock,
                                      Preparations preparations,
                                      Consumer<TicketAlarm> alarms) {
        return new SealSweep(tickets,
                             identities,
                             runner,
                             manager,
                             sealer,
                             host,
                             agentVersion,
                             clock,
                             preparations,
                             alarms);
    }

    /// One pass: every started ticket's unit is read, and an ended one is sealed, each ticket on its own. A failure is the ticket's alarm and
    /// never the pass's (FER, see the type's text); the next poll runs the pass again.
    public Result<Unit> sweep(long epoch) {
        return tickets.tickets()
                      .onFailure(cause -> alarms.accept(TicketAlarm.ofSweep(cause)))
                      .fold(cause -> success(unit()),
                            ids -> each(ids, epoch));
    }

    private Result<Unit> each(List<TicketId> ids, long epoch) {
        return ids.stream()
                  .filter(id -> !tickets.settled(id))
                  .map(id -> isolated(id, epoch))
                  .reduce(success(unit()),
                          (left, right) -> left);
    }

    private Result<Unit> isolated(TicketId id, long epoch) {
        return started(id, epoch).onFailure(cause -> alarms.accept(TicketAlarm.ofTicket("seal", id, cause)))
                      .fold(cause -> success(unit()),
                            done -> success(unit()));
    }

    private Result<Unit> started(TicketId id, long epoch) {
        return identities.find(id)
                         .flatMap(found -> tickets.grantedAt(id)
                                                  .fold(cause -> unparseableGrant(cause,
                                                                                  found.isPresent(),
                                                                                  id,
                                                                                  epoch),
                                                        granted -> granted.map(at -> found.isPresent()
                                                                                     ? read(id, epoch)
                                                                                     : unstarted(id, epoch, at))
                                                                          .or(() -> success(unit()))));
    }

    /// F4 (#364), FER (degrade forward): a started unit whose `grant.json` does not parse (an old agent's shape) is read and sealed ONCE, now, like any ended unit: the seal reads the window from that same `grant.json`,
    /// fails with the same named cause (`GrantUnparseable`), and `Sealer` absorbs it as an `unreadable` window that carries the cause in the record. What this earns: one terminal record, no alarm on every poll, the tick
    /// settled (the sweep skips it). #516 item 1, design-out: a ticket with no unit identity (revoked, or never started) and an unparseable grant has nothing to seal against and no window to read, so it is treated like
    /// a ticket with no grant (see `unstarted`): left to the controller's backstop, no alarm. What this earns: no `seal-failed` on every poll for a ticket the controller settles itself. Any other grant failure stays the ticket's alarm.
    /// Pinned by `UnparseableGrantSealsOnceTest` and `UnparseableGrantWithoutUnitSettlesTest`.
    private Result<Unit> unparseableGrant(Cause cause, boolean unitStarted, TicketId id, long epoch) {
        return cause instanceof TicketStore.GrantUnparseable
               ? unparseable(unitStarted, id, epoch)
               : cause.result();
    }

    private Result<Unit> unparseable(boolean unitStarted, TicketId id, long epoch) {
        return unitStarted
               ? read(id, epoch)
               : success(unit());
    }

    /// A ticket with an `accept.json` and no `grant.json` (the grant fails on every poll, or has not been written yet) is left to the controller (#329, v331 F1+F3): its row is RUNNING
    /// from the CAS on with a stored `since`, and the controller's backstop (`Ticket.lapsed`, written at any poll) seals it past that time + `SealBound.PREPARE` + run deadline + grace.
    /// The agent keeps no count of its own: an in-memory first sight restarts with the agent and one entry per ticket would outlive the ticket.
    /// A granted ticket with no `unit.json` never had its unit started. One whose workspace could not be prepared (`Preparations`: a `SourceError`, or the
    /// deadline) is sealed at once, as `PrepareExits` says, and its preparation is forgotten once the record is durable (C-SSTART-B2-SOURCE); the seal is
    /// this sweep's, so the poll that finds the failure is the poll that seals. Any other (a start that fails on every poll, alarmed per poll by the book) is
    /// sealed LOST(`start-failed`) once past its run deadline, counted from the grant (C-POLL-ISOLATE-A), because nothing else moves such a RUNNING ticket
    /// to a terminal state. A spec without a run deadline has none to pass and is left to the next poll's start [guess]. The seal releases no unit: there is none.
    private Result<Unit> unstarted(TicketId id, long epoch, UtcInstant grantedAt) {
        return tickets.accept(id)
                      .flatMap(accept -> switch (preparations.state(id)) {
            case PrepareState.Failed failed -> unprepared(id,
                                                          epoch,
                                                          accept.flatMap(AcceptRecord::spec),
                                                          failed.cause());
            case PrepareState.NotBegun _, PrepareState.Pending _, PrepareState.Ready _ -> overdue(accept,
                                                                                                  grantedAt.value())
                                                                                          ? sealUnstarted(id,
                                                                                                          epoch,
                                                                                                          accept.flatMap(AcceptRecord::spec))
                                                                                          : success(unit());
        });
    }

    /// The failure of the preparation is the ticket's local alarm (the record carries the exit, not the cause), and the preparation is forgotten only after the
    /// seal: a seal that fails is retried by the next poll with the same cause.
    private Result<Unit> unprepared(TicketId id, long epoch, Option<Spec> spec, Cause cause) {
        return alarmed(id, cause).flatMap(done -> sealRecord(id,
                                                             epoch,
                                                             spec,
                                                             (builder, isolated) -> SealJob.unprepared(builder,
                                                                                                       isolated,
                                                                                                       cause)))
                      .map(done -> preparations.forget(id));
    }

    private Result<Unit> alarmed(TicketId id, Cause cause) {
        return cause.<Unit> result()
                    .onFailure(failure -> alarms.accept(TicketAlarm.ofTicket("prepare", id, failure)))
                    .fold(failure -> success(unit()),
                          done -> success(unit()));
    }

    private boolean overdue(Option<AcceptRecord> accept, Instant since) {
        return accept.flatMap(AcceptRecord::spec)
                     .flatMap(Spec::runDeadlineSeconds)
                     .map(seconds -> since.plusSeconds(seconds)
                                          .isBefore(clock.instant()))
                     .or(false);
    }

    private Result<Unit> sealUnstarted(TicketId id, long epoch, Option<Spec> spec) {
        return sealRecord(id, epoch, spec, SealJob::startFailed);
    }

    private Result<Unit> sealRecord(TicketId id,
                                    long epoch,
                                    Option<Spec> spec,
                                    Fn2<SealJob, RecordBuilder, Boolean> job) {
        return Result.all(UtcInstant.utcInstant(clock.instant()),
                          tickets.cancelRequested(id))
                     .map((now, cancelled) -> job.apply(RecordBuilder.recordBuilder(id,
                                                                                    host,
                                                                                    epoch,
                                                                                    agentVersion,
                                                                                    now,
                                                                                    spec,
                                                                                    cancelled),
                                                        isolated(spec)))
                     .flatMap(sealer::seal)
                     .fold(cause -> cause instanceof UnitError.AlreadySealed
                                    ? success(unit())
                                    : cause.<Unit> result(),
                           done -> success(unit()));
    }

    private static boolean isolated(Option<Spec> spec) {
        return spec.map(stated -> stated.net() == NetMode.ISOLATED)
                   .or(false);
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

    /// `AlreadySealed` is released again; `OwnSnapshot.Pending` is "not yet" (I-W1: the unit's copy of its own counters is not there, its bound has not passed): nothing is written, no alarm, and the next poll asks again from
    /// the same two facts, the unit's exit time and the copy, so an agent that restarted meanwhile loses nothing. Anything else is the ticket's failure.
    private Result<Unit> afterRefusal(Cause cause, TicketId id, UnitStatus status) {
        return switch (cause) {
            case UnitError.AlreadySealed _ -> released(id, status);
            case OwnSnapshot.Pending _ -> success(unit());
            default -> cause.result();
        };
    }

    private Result<Unit> released(TicketId id, UnitStatus status) {
        return status instanceof Loaded
               ? sealer.release(id)
               : success(unit());
    }

    private Result<SealJob> job(TicketId id, long epoch, UnitStatus status) {
        return Result.all(tickets.accept(id),
                          submittedAt(status),
                          tickets.cancelRequested(id))
                     .map((accept, submitted, cancelled) -> jobOf(id,
                                                                  epoch,
                                                                  submitted,
                                                                  accept.flatMap(AcceptRecord::spec),
                                                                  cancelled));
    }

    private SealJob jobOf(TicketId id, long epoch, UtcInstant submittedAt, Option<Spec> spec, boolean cancelRequested) {
        return SealJob.sealJob(RecordBuilder.recordBuilder(id,
                                                           host,
                                                           epoch,
                                                           agentVersion,
                                                           submittedAt,
                                                           spec,
                                                           cancelRequested),
                               isolated(spec));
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
}
