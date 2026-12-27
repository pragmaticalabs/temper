package org.pragmatica.temper.v2.agent.entry;

import java.util.List;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.entry.EpochRule.Adopted;
import org.pragmatica.temper.v2.agent.entry.EpochRule.Current;
import org.pragmatica.temper.v2.agent.entry.EpochRule.Ignored;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// One poll and the application of its answer, in IB1's order (design 5.1; one poll in flight, answers applied in order): the
/// offers are accepted (step 1), the controller's compare-and-set has run (step 2, between the send and the read of the answer),
/// the answer is read (step 3), and the ids in `running[]` that have an `accept.json` get a grant and a unit, the ids in
/// `revoked[]` are deleted (step 4); then the ended units are sealed and released (`sealEnded`, one sweep per poll: N3 a) and the ids
/// the answer stated as running that have no directory are kept for `unknown[]` (`reconcile`, IB2). The loop owns that order and the fault points between its steps; everything it
/// reads or writes is a seam. A step that fails for ONE ticket is that ticket's outcome and never the poll's (C-POLL-ISOLATE): the book answers it with the ticket's `refused[]` entry or local alarm and the poll goes on. A failure of the host as a whole (the transport, the book unreadable, the guards and mounts) ends the poll, and the next answer states the work again.
public record PollLoop(PollSource source,
                       PollTransport transport,
                       JobBook book,
                       AnswerExtras extras,
                       EpochStore epochs,
                       FaultHook hooks) {
    public PollLoop(PollSource source,
                    PollTransport transport,
                    JobBook book,
                    AnswerExtras extras,
                    EpochStore epochs,
                    FaultHook hooks) {
        this.source = source;
        this.transport = transport;
        this.book = book;
        this.extras = extras;
        this.epochs = epochs;
        this.hooks = hooks;
        Components.nonNull(this);
    }

    public static PollLoop pollLoop(PollSource source,
                                    PollTransport transport,
                                    JobBook book,
                                    AnswerExtras extras,
                                    EpochStore epochs,
                                    FaultHook hooks) {
        return new PollLoop(source, transport, book, extras, epochs, hooks);
    }

    public Result<Unit> pollOnce() {
        return epochs.read()
                     .flatMap(source::snapshot)
                     .flatMap(transport::exchange)
                     .map(reply -> hooks.at(FaultPoint.ANSWER_READ, reply))
                     .flatMap(this::apply);
    }

    private Result<Unit> apply(PollReply reply) {
        return switch (reply) {
            case PollReply.Answered answered -> epochs.read().flatMap(owned -> admit(owned, answered.body()));
            case PollReply.Retired retired -> switches(Option.none(), Option.none()).flatMap(done -> book.retire()).flatMap(done -> epochs.write(0));
        };
    }

    private Result<Unit> admit(long owned, AnswerBody answer) {
        return switch (EpochRule.decide(owned, answer.epoch())) {
            case Ignored ignored -> switches(Option.none(), Option.none());
            case Current current -> applyAnswer(current.epoch(), answer);
            case Adopted adopted -> adopt(adopted.epoch()).flatMap(done -> applyAnswer(adopted.epoch(), answer));
        };
    }

    /// Discard first, then own: a kill between the two leaves the epoch unowned, so the next answer (the agent polls with epoch 0
    /// and is told its epoch again) adopts again and the discard, idempotent, finishes. The other order owned the epoch with the
    /// older directories still on disk, and the next answer, of the own epoch, never discarded them. `retire` has the same order.
    private Result<Unit> adopt(long epoch) {
        return book.discardOlderThan(epoch)
                   .flatMap(done -> epochs.write(epoch));
    }

    private Result<Unit> applyAnswer(long epoch, AnswerBody answer) {
        return switches(answer.overbookPercent(),
                        answer.smallSlot()).map(done -> book.memoryLimit(answer.hCtlOverride()))
                       .flatMap(done -> sequence(answer.offers(),
                                                 this::accept))
                       .flatMap(done -> sequence(answer.running(),
                                                 id -> start(epoch,
                                                             answer.answerSeq(),
                                                             id)))
                       .flatMap(done -> book.reconcile(answer.running()))
                       .flatMap(done -> sequence(answer.revoked(),
                                                 this::revoke))
                       .flatMap(done -> book.sealEnded(epoch))
                       .flatMap(done -> extras.apply(answer));
    }

    /// Stated before the offers of the same answer are judged. An answer that is not applied (of another epoch, or a `410`) ends overbooking
    /// and the small slot, whatever it states: the host then books up to `H`, which is always allowed (MARKED GUESS). It leaves the memory limit
    /// as it was: the limit only lowers what the host books.
    private Result<Unit> switches(Option<Integer> percent, Option<Boolean> slot) {
        return success(book.overbook(percent)).map(_ -> book.smallSlot(slot));
    }

    private Result<Unit> accept(Offer offer) {
        return book.accept(offer)
                   .map(written -> hooks.at(FaultPoint.ACCEPT_WRITTEN, written));
    }

    private Result<Unit> start(long epoch, long answerSeq, TicketId id) {
        return book.grant(id, epoch, answerSeq)
                   .flatMap(granted -> granted.map(this::run)
                                              .or(success(unit())));
    }

    private Result<Unit> run(TicketId id) {
        return book.start(hooks.at(FaultPoint.GRANT_WRITTEN, id));
    }

    private Result<Unit> revoke(TicketId id) {
        return book.revoke(hooks.at(FaultPoint.ACCEPT_DELETING, id));
    }

    private static <T> Result<Unit> sequence(List<T> items, Fn1<Result<Unit>, T> step) {
        return items.stream()
                    .reduce(success(unit()),
                            (done, item) -> done.flatMap(finished -> step.apply(item)),
                            (left, right) -> left);
    }
}
