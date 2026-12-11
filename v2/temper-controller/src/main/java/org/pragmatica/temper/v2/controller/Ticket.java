package org.pragmatica.temper.v2.controller;

import java.time.Duration;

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
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// One `tickets` row and the controller's rows of the ticket table (§3.1). Every transition is a pure function from the row
/// read in the caller's transaction to the row it writes; a transition whose guard does not hold returns the row unchanged, so
/// a repeat is idempotent (IB1: the agent re-lists, the CAS is idempotent for the same `(id, seq, epoch)`).
/// `lastSeq` is the seq of the latest offer: each offer takes the next one, so a late `accepted[]` for an older offer of the
/// same ticket fails the CAS even on the same host and epoch.
public record Ticket(Submission submission, long lastSeq, TicketState state) {
    /// `K` = 3 poll intervals (IB3).
    public static final Duration OFFER_LIFETIME = Duration.ofSeconds(15);

    public static Ticket ticket(Submission submission, long lastSeq, TicketState state) {
        return new Ticket(submission, lastSeq, state);
    }

    /// The `submit` row: a ticket that passed its guards is `WAITING`.
    public static Ticket waiting(Submission submission) {
        return new Ticket(submission, 0, Waiting.waiting());
    }

    public TicketId id() {
        return submission.id();
    }

    /// The lazy rows, at any poll or read: an offer older than `K` returns to `WAITING` (IB3), then a `WAITING` ticket past its
    /// queue deadline seals `EXPIRED` (AD8).
    public Ticket lapsed(ReadClock clock) {
        return offerLapsed(clock).deadlineLapsed(clock);
    }

    /// `WAITING -> OFFERED(h, epoch, seq)`, `seq` the next of this ticket.
    public Ticket offeredTo(HostName host, long epoch, UtcInstant at) {
        return state instanceof Waiting
               ? new Ticket(submission, lastSeq + 1, Offered.offered(host, epoch, lastSeq + 1, at))
               : this;
    }

    /// IB1 step 2, the CAS `OFFERED(h, epoch, seq) -> RUNNING(h, epoch)`: all three must match the row. Any other row is
    /// returned unchanged; the answer then states the id from that row (`Statement`).
    public Ticket accepted(HostName host, long epoch, long seq) {
        return state instanceof Offered(var offeredHost, var offeredEpoch, var offeredSeq, _) && offeredHost.equals(host) && offeredEpoch == epoch && offeredSeq == seq
               ? withState(Running.running(host, epoch, false))
               : this;
    }

    /// `refused[]` from the offer's epoch: `OFFERED -> WAITING`, alarm `offer-refused` (AD10).
    public Ticket refusedBy(HostName host, long epoch, String reason, UtcInstant at) {
        return isOfferedTo(host, epoch)
               ? withState(Waiting.waitingAfterRefusal(reason, at))
               : this;
    }

    /// The id in that epoch's `unknown[]`: `RUNNING -> SEALED(LOST: agent-unknown)` (IB2); a row whose cancel was requested (`cancel_requested`) is `SEALED(CANCELLED)`: the agent that
    /// dropped the job at the cancel has nothing left to seal, and the cancel is what ended it (#329).
    public Ticket unknownTo(HostName host, long epoch, UtcInstant at) {
        return isRunningOn(host, epoch)
               ? withState(Sealed.sealed(cancelRequested()
                                         ? Verdict.Cancelled.cancelled()
                                         : Verdict.Lost.lost(LostReason.AGENT_UNKNOWN),
                                         at))
               : this;
    }

    /// `temper host retire h`: `RUNNING -> SEALED(LOST: host-retired)` (§3.2). An `OFFERED` ticket on h is left to `K` (IB3):
    /// the retired epoch's `accepted[]` never reaches the CAS, its poll answers `410`.
    public Ticket retiredFrom(HostName host, UtcInstant at) {
        return state instanceof Running running && running.host()
                                                          .equals(host)
               ? withState(Sealed.sealed(Verdict.Lost.lost(LostReason.HOST_RETIRED), at))
               : this;
    }

    /// C-S3-CANCEL, the lane's cancel: accepted only when the request's lane equals the lane recorded at submit, else
    /// [LaneMismatch] and the row is unchanged. It binds every non-admin cancel (as amended: the admin cancel bypasses it, and the
    /// admin key authenticates that bypass). The lane is named by the submit-role caller: the compare guards a lane against
    /// cancelling another lane's ticket, the submit key authenticates the caller. `ticketLane` is the lane column of the row
    /// (the core's `Submission` does not carry it).
    public Result<Ticket> cancelledBy(String ticketLane, String requestLane, UtcInstant at) {
        return ticketLane.equals(requestLane)
               ? cancelledByRole(at)
               : LaneMismatch.laneMismatch(id(), requestLane).result();
    }

    /// `cancel` with no lane compare: `WAITING`/`OFFERED -> SEALED(CANCELLED)` at once (IB3), `RUNNING` sets `cancel_requested`
    /// only. For the admin-role route, which bypasses the lane compare by its role (the admin key is the caller's authority);
    /// the lane's own cancel is [#cancelledBy].
    public Result<Ticket> cancelledByRole(UtcInstant at) {
        return switch (state) {
            case Waiting _, Offered _ -> Result.success(withState(Sealed.sealed(Verdict.Cancelled.cancelled(), at)));
            case Running running -> Result.success(withState(Running.running(running.host(), running.epoch(), true)));
            case Sealed _, Ingested _ -> TicketAlreadySealed.ticketAlreadySealed(id()).result();
        };
    }

    /// IB4, `PUT records/<id>`: accepted only from the epoch that holds the lease (`201`, the row turns `INGESTED`), or as a
    /// repeat of the stored hash (`200`). A different hash for a stored record is a conflict and the first hash stays; every
    /// other upload is not the lease holder's. Both are `409`.
    public Result<Upload> uploaded(HostName host, long epoch, String hash, UtcInstant at) {
        return switch (state) {
            case Running(var holder, var holderEpoch, _) when holder.equals(host) && holderEpoch == epoch -> Result.success(stored(hash,
                                                                                                                                   at));
            case Ingested(var stored, _) when stored.equals(hash) -> Result.success(Upload.Repeat.repeat(this));
            case Ingested _ -> RecordConflict.recordConflict(id()).result();
            case Waiting _, Offered _, Running _, Sealed _ -> NotLeaseHolder.notLeaseHolder(id()).result();
        };
    }

    public boolean isRunningOn(HostName host, long epoch) {
        return state instanceof Running(var holder, var holderEpoch, _)
               && holder.equals(host)
               && holderEpoch == epoch;
    }

    public boolean isOfferedTo(HostName host, long epoch) {
        return state instanceof Offered(var offeredHost, var offeredEpoch, _, _)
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

    private Upload stored(String hash, UtcInstant at) {
        return Upload.Stored.stored(withState(Ingested.ingested(hash, at)));
    }

    private Ticket withState(TicketState next) {
        return new Ticket(submission, lastSeq, next);
    }
}
