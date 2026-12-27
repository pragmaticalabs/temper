package org.pragmatica.temper.v2.agent.entry;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// SEAM (job book, WP3): the files and units IB1 and IB2 act on. The loop owns the order of the steps and the fault points
/// between them; the book owns what each step writes. Every step is idempotent for the same `(id, seq, epoch)`: a crash at any
/// step leaves a state the next answer states again, so no step needs a timer.
///
/// A FAILED `Result` of `accept`, `grant`, `start`, `revoke` or `sealEnded` is a failure of the host as a whole (C-POLL-ISOLATE): the ticket's own
/// failure is the book's own outcome for that ticket (its `refused[]` entry or its local alarm) and the step answers success, so the loop goes
/// on to the next ticket and the next step.
public interface JobBook {
    /// O-1224, before IB1 step 1: how far the offers of this answer, and the polls after it, may book past `H`; none: not at all.
    Unit overbook(Option<Integer> percent);
    /// temper#624, before IB1 step 1: whether this answer switches the small slot on; none: off.
    Unit smallSlot(Option<Boolean> stated);
    /// Before IB1 step 1: the most memory, in bytes, the jobs of this host may book together (`H_ctl_override`); none: `H` alone decides.
    Unit memoryLimit(Option<Long> bytes);
    /// IB1 step 1: checks the offer (AD3) and writes `accept.json`, which counts in the job book at once.
    Result<Unit> accept(Offer offer);
    /// IB1 step 4, first half: on `running[]`, writes `grant.json` (the epoch, the answer's `answer_seq`, the window baseline of
    /// AD5a) for an id that has `accept.json`; the id comes back, or `none` when it has no `accept.json` (IB2 handles that id).
    Result<Option<TicketId>> grant(TicketId id, long epoch, long answerSeq);
    /// IB1 step 4, second half: `systemd-run --unit=temper-job-<id>`.
    Result<Unit> start(TicketId id);
    /// IB1 step 4 and IB2, `revoked[]`: deletes `accept.json` and releases the budget, or stops the unit, discards, never seals.
    Result<Unit> revoke(TicketId id);
    /// On a new epoch: discards every directory of an older epoch (design 3.2).
    Result<Unit> discardOlderThan(long epoch);
    /// The ended-unit sweep (N3 a): reads the unit of every started ticket and seals, then releases, one that has ended. One step per poll,
    /// after the accepts and starts; `epoch` is the epoch the agent owns.
    Result<Unit> sealEnded(long epoch);
    /// IB2 "no directory, no unit, in `running[]`": the ids the answer states as running that the book has no directory for are what the next
    /// poll lists under `unknown[]`.
    Result<Unit> reconcile(List<TicketId> running);
    /// On `410` (design 3.2): stops every `temper-job-*` unit, discards their directories without sealing, reports `H=0` from now
    /// on and raises a local alarm.
    Result<Unit> retire();
}
