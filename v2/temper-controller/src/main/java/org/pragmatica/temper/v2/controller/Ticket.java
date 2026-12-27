package org.pragmatica.temper.v2.controller;

import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.ControllerError.LaneMismatch;
import org.pragmatica.temper.v2.controller.ControllerError.NotLeaseHolder;
import org.pragmatica.temper.v2.controller.ControllerError.RecordConflict;
import org.pragmatica.temper.v2.controller.ControllerError.TicketAlreadySealed;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.SealBound;
import org.pragmatica.temper.v2.protocol.verdict.StoredVerdict;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// One `tickets` row and the controller's rows of the ticket table (§3.1). Every transition is a pure function from the row
/// read in the caller's transaction to the row it writes; a transition whose guard does not hold returns the row unchanged, so
/// a repeat is idempotent (IB1: the agent re-lists, the CAS is idempotent for the same `(id, seq, epoch)`).
/// `lastSeq` is the seq of the latest offer: each offer takes the next one, so a late `accepted[]` for an older offer of the
/// same ticket fails the CAS even on the same host and epoch.
/// `refusals` are the version-bound refusals the ticket holds while it is `WAITING` or `OFFERED` (one per host, `VersionRefusal`): the controller's per-ticket record of who refused it at which agent version,
/// which the seal decision (`sealedWhenRefusedByAll`) and the offer walk (`runnableOn`) read. It is stored in the row's `state_detail`, so a controller restart keeps it.
public record Ticket(Submission submission,
                     long lastSeq,
                     TicketState state,
                     List<VersionRefusal> refusals,
                     boolean stated) {
    /// `K` = 3 poll intervals (IB3).
    public static final Duration OFFER_LIFETIME = Duration.ofSeconds(15);
    /// #329 backstop: how long past the end of its run (accept + `SealBound.PREPARE` + run deadline: RuntimeMaxSec counts from the unit's start) a RUNNING row waits for its host to seal it before the controller seals it `LOST(host-unsealed)`.
    /// At the run deadline the unit's `RuntimeMaxSec` has ended the job; the host then seals and uploads within a few polls (a poll is 5 s), and a seal that
    /// failed is retried every poll. 10 minutes is about 120 polls: a host that has not sealed in that many is not going to (a fault the agent cannot
    /// heal itself), while a slow but healthy seal is never overtaken. [guess] the value; the real seal-to-ingest latency settles it.
    public static final Duration HOST_SEAL_GRACE = Duration.ofMinutes(10);

    public static Ticket ticket(Submission submission, long lastSeq, TicketState state) {
        return new Ticket(submission, lastSeq, state, List.of(), false);
    }

    public static Ticket ticket(Submission submission, long lastSeq, TicketState state, List<VersionRefusal> refusals) {
        return new Ticket(submission, lastSeq, state, List.copyOf(refusals), false);
    }

    /// The `submit` row: a ticket that passed its guards is `WAITING`.
    public static Ticket waiting(Submission submission) {
        return new Ticket(submission, 0, Waiting.waiting(), List.of(), false);
    }

    /// The row as read with `tickets.sealed_hash` present (`stated`) or absent: the poll's statement of the record's hash, which is a column of its own, not part of the state. A
    /// row whose hash is stated has been sealed by its host and waits for the upload; the backstop reads it (it never lapses such a row by a clock).
    public Ticket statedAs(boolean sealedHashStated) {
        return new Ticket(submission, lastSeq, state, refusals, sealedHashStated);
    }

    public TicketId id() {
        return submission.id();
    }

    /// The lazy rows, at any poll or read: an offer older than `K` returns to `WAITING` (IB3), then a `WAITING` ticket past its
    /// queue deadline seals `EXPIRED` (AD8), and a `RUNNING` ticket its host never sealed seals `LOST(host-unsealed)` (#329), or `CANCELLED` when its cancel was requested (#563).
    /// The WRITE path (a poll of the row's host, `retire`, `cancel`): every lapse is applied, so a `RUNNING` row past its backstop bound becomes the `LOST(host-unsealed)` the caller writes.
    public Ticket lapsed(ReadClock clock) {
        return offerLapsed(clock).deadlineLapsed(clock)
                          .unsealedLapsed(clock);
    }

    /// The READ path (a ticket read, a list, a dedup, a log read, a wait): the offer and queue lapses only. A read never writes, so a `RUNNING` row past its bound is not
    /// sealed here: it reads `OVERDUE(host-silent)` (`overdue`), which a late upload from its host still turns `INGESTED`, until a transaction on the row writes the `LOST`.
    public Ticket viewed(ReadClock clock) {
        return offerLapsed(clock).deadlineLapsed(clock);
    }

    /// True when this row is `RUNNING` past the backstop bound (`SealBound.PREPARE` + run deadline + `HOST_SEAL_GRACE` after its `since`) and not yet written `LOST`.
    public boolean overdue(ReadClock clock) {
        return state instanceof Running running && sealOverdue(running, clock);
    }

    /// `cancel` after the lapse: a row the lapse seals `LOST(host-unsealed)` is that written lapse (the cancel finds the row sealed); any other row takes the cancel as before.
    public Result<Ticket> lapsedThenCancelledByRole(ReadClock clock) {
        var lapsed = lapsed(clock);

        return state instanceof Running && lapsed.state() instanceof Sealed
               ? Result.success(lapsed)
               : lapsed.cancelledByRole(clock.now());
    }

    /// The lane's `cancel` after the lapse; as [#lapsedThenCancelledByRole] with the lane compare first.
    public Result<Ticket> lapsedThenCancelledBy(String ticketLane,
                                                Option<String> parentLane,
                                                String requestLane,
                                                ReadClock clock) {
        var lapsed = lapsed(clock);

        return state instanceof Running && lapsed.state() instanceof Sealed
               ? (mayCancel(ticketLane, parentLane, requestLane)
                  ? Result.success(lapsed)
                  : LaneMismatch.laneMismatch(id(), ticketLane, requestLane).result())
               : lapsed.cancelledBy(ticketLane, parentLane, requestLane, clock.now());
    }

    /// `WAITING -> OFFERED(h, epoch, seq)`, `seq` the next of this ticket.
    public Ticket offeredTo(HostName host, long epoch, UtcInstant at) {
        return offeredTo(host, epoch, at, false);
    }

    /// [#offeredTo] for the host's small slot when `slot` (temper#624); the mark stays with the row while it is offered and running.
    public Ticket offeredTo(HostName host, long epoch, UtcInstant at, boolean slot) {
        return state instanceof Waiting
               ? new Ticket(submission,
                            lastSeq + 1,
                            Offered.offered(host, epoch, lastSeq + 1, at, slot),
                            refusals,
                            stated)
               : this;
    }

    /// IB1 step 2, the CAS `OFFERED(h, epoch, seq) -> RUNNING(h, epoch)`: all three must match the row. Any other row is
    /// returned unchanged; the answer then states the id from that row (`Statement`).
    public Ticket accepted(HostName host, long epoch, long seq, UtcInstant at) {
        return state instanceof Offered(var offeredHost, var offeredEpoch, var offeredSeq, _, var slot) && offeredHost.equals(host) && offeredEpoch == epoch && offeredSeq == seq
               ? withState(Running.running(host, epoch, false, Option.some(at), slot))
               : this;
    }

    /// #329 first-seen: a `RUNNING` row on this host and epoch stored before `since` existed (no accept time) takes `at`, the controller's time of the first poll that
    /// reads it, as its `since`. The poll round writes the changed row, so the bound is durable across a controller restart; a row that has a `since` is returned unchanged.
    public Ticket firstSeenOn(HostName host, long epoch, UtcInstant at) {
        return state instanceof Running running && isRunningOn(host, epoch) && running.since()
                                                                                      .isEmpty()
               ? withState(Running.running(host, epoch, running.cancelRequested(), Option.some(at), running.slot()))
               : this;
    }

    /// `refused[]` from the offer's epoch: `OFFERED -> WAITING`, alarm `offer-refused` (AD10). A reason no host or later poll can cure
    /// (`RefusalReason.specLevel`) seals the ticket `REFUSED(<reason>)` instead (#352), which `show` prints and no poll offers again. A version-bound reason
    /// (`RefusalReason.versionBound`) also records (`host`, `version`, reason) in the ticket, so the offer walk skips that host while it runs `version` and
    /// [#sealedWhenRefusedByAll] can seal once every ACTIVE host has refused (C-352b); `version` is the agent version of the poll that carries the refusal.
    public Ticket refusedBy(HostName host, long epoch, String reason, String version, UtcInstant at) {
        return isOfferedTo(host, epoch)
               ? knownRefusal(reason).fold(() -> waitingAfter(reason, at, refusals),
                                           known -> refusedFor(known, host, version, at))
               : this;
    }

    /// `WAITING` ticket, as the walk left it: when every host it waits for ([#waitsFor]) has a refusal that stands at
    /// that host's current agent version in `fleet`, it seals `REFUSED(<reason>)`; the verdict's text names every distinct standing refusal as `reason@host/version` (C-352c, [VersionRefusal#detailOf]); its
    /// `reason` is the first in that order. A DRAINING host is never offered a ticket that is not pinned to it, so it can never refuse; counting it would hold the ticket silent until the drain ends (C-352d), so it does not block
    /// the seal and its refusal, if any, is not named. RETIRED and NEW hosts, and a host whose agent does not run the ticket's kind (#550) or hold its repository (#565), are not asked either, and no ACTIVE host at all never seals. Any other row, and a ticket with a host that has not refused at its current version, is returned unchanged.
    public Ticket sealedWhenRefusedByAll(Fleet fleet, UtcInstant at) {
        return isWaiting() && !refusals.isEmpty()
               ? refusedByAll(fleet).flatMap(standing -> sealedOver(standing, at))
                             .fold(() -> this,
                                   this::withState)
               : this;
    }

    /// True when a refusal of this ticket stands at `host`: it refused at the agent version the host runs now, so offering it there again would be refused again.
    public boolean refusedAt(Host host) {
        return refusals.stream()
                       .anyMatch(refusal -> refusal.standsAt(host));
    }

    /// A host this ticket waits for: every ACTIVE one, or the pinned one alone, also while it is `DRAINING`. A drained host takes no work of the queue's own choice, but a build
    /// that names it is how a new or repaired one is checked before it is opened.
    public boolean waitsFor(Host host) {
        return ! submission.pinnedElsewhere(host.name())
               && (host.state() == HostState.ACTIVE || host.state() == HostState.DRAINING && submission.pin()
                                                                                                       .isPresent());
    }

    /// Whether the offer walk may place this ticket on `host`: its agent runs the ticket's kind (#550) and holds its repository (#565), and no refusal of the ticket stands there. The one question every
    /// placement and reservation of the walk asks, so a kind an agent has not reported is never offered to it and never holds it.
    public boolean runnableOn(Host host) {
        return host.builds(submission.spec()) && !refusedAt(host);
    }

    /// `REFUSED(<detail>)`, the detail naming every standing refusal; the verdict's reason is that of the first refusal in the detail's order, so it too is independent of arrival order.
    private static Option<Sealed> sealedOver(List<VersionRefusal> standing, UtcInstant at) {
        return Option.from(standing.stream().min(VersionRefusal.STABLE)).map(first -> Sealed.sealed(Verdict.Refused.refusedWith(first.reason(),
                                                                                                                                VersionRefusal.detailOf(standing)),
                                                                                                    at));
    }

    private Option<List<VersionRefusal>> refusedByAll(Fleet fleet) {
        var askable = fleet.hosts()
                           .stream()
                           .filter(this::waitsFor)
                           .filter(host -> host.builds(submission.spec()))
                           .toList();

        return askable.isEmpty() || !askable.stream()
                                            .allMatch(this::refusedAt)
               ? Option.none()
               : Option.some(refusals.stream().filter(refusal -> askable.stream()
                                                                        .anyMatch(refusal::standsAt)).toList());
    }

    private static Option<RefusalReason> knownRefusal(String reason) {
        return RefusalReason.refusalReason(reason).option();
    }

    private Ticket refusedFor(RefusalReason known, HostName host, String version, UtcInstant at) {
        return known.specLevel()
               ? withState(Sealed.sealed(Verdict.Refused.refused(known), at))
               : waitingAfter(known.text(),
                              at,
                              known.versionBound()
                              ? recorded(VersionRefusal.versionRefusal(host, version, known))
                              : refusals);
    }

    private Ticket waitingAfter(String reason, UtcInstant at, List<VersionRefusal> kept) {
        return new Ticket(submission, lastSeq, Waiting.waitingAfterRefusal(reason, at), kept, stated);
    }

    /// The refusals with `refusal` in place of any earlier one of the same host: a host holds one entry, the version it refused at last.
    private List<VersionRefusal> recorded(VersionRefusal refusal) {
        return Stream.concat(refusals.stream().filter(held -> !held.host()
                                                                   .equals(refusal.host())),
                             Stream.of(refusal))
                     .toList();
    }

    /// The id in that epoch's `unknown[]`: `RUNNING -> SEALED(LOST: agent-unknown)` (IB2); a row whose cancel was requested (`cancel_requested`) is `SEALED(CANCELLED)`: the agent that
    /// dropped the job at the cancel has nothing left to seal, and the cancel is what ended it (#329).
    public Ticket unknownTo(HostName host, long epoch, UtcInstant at) {
        return isRunningOn(host, epoch)
               ? withState(Sealed.sealed(cancelledOr(LostReason.AGENT_UNKNOWN), at))
               : this;
    }

    /// Whether a run that ended with `verdict` says nothing about what its job needs (#576, [LearnedBooking]): it is lost, cancelled
    /// or refused. A booking reads nothing else of a lost verdict, its reason included, so a host OOM moves no booking.
    static boolean saysNothingAboutItsUse(Verdict verdict) {
        return verdict instanceof Verdict.Lost || verdict instanceof Verdict.Cancelled || verdict instanceof Verdict.Refused;
    }

    /// #563: whatever way the controller ends a running row, a requested cancel is what ended it; only `CANCELLED` is never booked again.
    private Verdict cancelledOr(LostReason reason) {
        return cancelRequested()
               ? Verdict.Cancelled.cancelled()
               : Verdict.Lost.lost(reason);
    }

    /// `temper host retire h`: `RUNNING -> SEALED(LOST: host-retired)` (§3.2), or `SEALED(CANCELLED)` when its cancel was requested (#563). An `OFFERED` ticket on h is left to `K` (IB3):
    /// the retired epoch's `accepted[]` never reaches the CAS, its poll answers `410`.
    public Ticket retiredFrom(HostName host, UtcInstant at) {
        return state instanceof Running running && running.host()
                                                          .equals(host)
               ? withState(Sealed.sealed(cancelledOr(LostReason.HOST_RETIRED), at))
               : this;
    }

    /// C-S3-CANCEL, the lane's cancel: accepted only when the request's lane equals the lane recorded at submit or its parent lane
    /// (temper#553: the lane that asked for a `prove` job), else
    /// [LaneMismatch] and the row is unchanged. It binds every non-admin cancel (as amended: the admin cancel bypasses it, and the
    /// admin key authenticates that bypass). The lane is named by the submit-role caller: the compare guards a lane against
    /// cancelling another lane's ticket, the submit key authenticates the caller. `ticketLane` and `parentLane` are the lane columns of
    /// the row (the core's `Submission` does not carry them).
    public Result<Ticket> cancelledBy(String ticketLane, Option<String> parentLane, String requestLane, UtcInstant at) {
        return mayCancel(ticketLane, parentLane, requestLane)
               ? cancelledByRole(at)
               : LaneMismatch.laneMismatch(id(), ticketLane, requestLane).result();
    }

    private static boolean mayCancel(String ticketLane, Option<String> parentLane, String requestLane) {
        return ticketLane.equals(requestLane) || parentLane.map(requestLane::equals)
                                                           .or(false);
    }

    /// `cancel` with no lane compare: `WAITING`/`OFFERED -> SEALED(CANCELLED)` at once (IB3), `RUNNING` sets `cancel_requested`
    /// only. For the admin-role route, which bypasses the lane compare by its role (the admin key is the caller's authority);
    /// the lane's own cancel is [#cancelledBy].
    public Result<Ticket> cancelledByRole(UtcInstant at) {
        return switch (state) {
            case Waiting _, Offered _ -> Result.success(withState(Sealed.sealed(Verdict.Cancelled.cancelled(), at)));
            case Running running -> Result.success(withState(Running.running(running.host(),
                                                                             running.epoch(),
                                                                             true,
                                                                             running.since(),
                                                                             running.slot())));
            case Sealed _, Ingested _ -> TicketAlreadySealed.ticketAlreadySealed(id()).result();
        };
    }

    /// IB4, `PUT records/<id>`: accepted only from the epoch that holds the lease (`201`, the row turns `INGESTED` holding `sealed`, the verdict the seal derived, #445), or as a
    /// repeat of the stored hash (`200`). A different hash for a stored record is a conflict and the first hash stays; a ticket
    /// that is already sealed names that (`TicketAlreadySealed`, #453: it never heals); every other upload is not the lease holder's. All are `409`.
    public Result<Upload> uploaded(HostName host, long epoch, String hash, StoredVerdict sealed, UtcInstant at) {
        return switch (state) {
            case Running(var holder, var holderEpoch, _, _, _) when holder.equals(host) && holderEpoch == epoch -> Result.success(stored(hash,
                                                                                                                                         sealed,
                                                                                                                                         at));
            case Ingested(var stored, _, _) when stored.equals(hash) -> Result.success(Upload.Repeat.repeat(this));
            case Ingested _ -> RecordConflict.recordConflict(id()).result();
            case Sealed _ -> TicketAlreadySealed.ticketAlreadySealed(id()).result();
            case Waiting _, Offered _, Running _ -> NotLeaseHolder.notLeaseHolder(id()).result();
        };
    }

    public boolean isRunningOn(HostName host, long epoch) {
        return state instanceof Running(var holder, var holderEpoch, _, _, _)
               && holder.equals(host)
               && holderEpoch == epoch;
    }

    public boolean isOfferedTo(HostName host, long epoch) {
        return state instanceof Offered(var offeredHost, var offeredEpoch, _, _, _)
               && offeredHost.equals(host)
               && offeredEpoch == epoch;
    }

    /// `eligible_since`: when this ticket last became eligible for a grant, its submit time or the time it returned to `WAITING` (a refused or lapsed offer).
    public UtcInstant eligibleSince() {
        return state instanceof Waiting(_, var since)
               ? since.or(submission.submittedAt())
               : submission.submittedAt();
    }

    public boolean isWaiting() {
        return state instanceof Waiting;
    }

    public boolean cancelRequested() {
        return state instanceof Running running && running.cancelRequested();
    }

    private Ticket offerLapsed(ReadClock clock) {
        return state instanceof Offered offered && clock.pastBy(offered.at(), OFFER_LIFETIME)
               ? withState(Waiting.waitingSince(clock.now()))
               : this;
    }

    private Ticket deadlineLapsed(ReadClock clock) {
        return state instanceof Waiting && clock.past(submission.deadline())
               ? withState(Sealed.sealed(Verdict.Expired.expired(), clock.now()))
               : this;
    }

    /// The backstop (#329): a RUNNING row more than `SealBound.PREPARE` plus the run deadline plus `HOST_SEAL_GRACE` after its accept is sealed by the controller, whatever the host
    /// does. A spec without a run deadline (the agent refuses it, so it seals `REFUSED`) and a row stored before `since` existed is given its `since` by the first poll that reads it (`firstSeenOn`), so it has no bound only until then.
    private Ticket unsealedLapsed(ReadClock clock) {
        return state instanceof Running running && sealOverdue(running, clock)
               ? withState(Sealed.sealed(cancelledOr(LostReason.HOST_UNSEALED), clock.now()))
               : this;
    }

    /// C-453-2: a row whose `sealed_hash` is stated is never overdue by a clock: it leaves RUNNING by its upload or by `retire` (`LOST(host-retired)`), and a dead host that is not
    /// retired keeps it RUNNING (upload-overdue, not a clock lapse, is the signal). Only an unstated row, whose host never sealed it, has the bound.
    private boolean sealOverdue(Running running, ReadClock clock) {
        return ! stated && running.since()
                                  .flatMap(since -> submission.spec()
                                                              .runDeadlineSeconds()
                                                              .map(seconds -> runBound(seconds).plus(HOST_SEAL_GRACE))
                                                              .map(bound -> clock.pastBy(since, bound)))
                                  .or(false);
    }

    /// From the accept to the end of a run: `SealBound.PREPARE` plus the run deadline (`RuntimeMaxSec` counts from the unit's start). The one function the backstop
    /// and `Admission`'s end times share.
    public static Duration runBound(long runDeadlineSeconds) {
        return Duration.ofSeconds(runDeadlineSeconds).plus(SealBound.PREPARE);
    }

    private Upload stored(String hash, StoredVerdict sealed, UtcInstant at) {
        return Upload.Stored.stored(withState(Ingested.ingested(hash, at, sealed)));
    }

    /// The refusals stay only while the ticket is `WAITING` or `OFFERED`: no later state reads them.
    private Ticket withState(TicketState next) {
        return new Ticket(submission,
                          lastSeq,
                          next,
                          next instanceof Waiting || next instanceof Offered
                          ? refusals
                          : List.of(),
                          stated);
    }
}
