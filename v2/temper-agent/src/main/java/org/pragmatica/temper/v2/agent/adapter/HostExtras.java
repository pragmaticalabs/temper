package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.Cancellation;
import org.pragmatica.temper.v2.agent.book.TicketBytes;
import org.pragmatica.temper.v2.agent.upload.AckHandler;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Sealed;
import org.pragmatica.temper.v2.agent.entry.AgentError;
import org.pragmatica.temper.v2.agent.entry.AnswerExtras;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The answer's statements that are not IB1's offers, `running[]` and `revoked[]`, and the record path (RP-A), in this order: `cancels[]` are carried out (a cancelled job
/// is recorded as cancelled and revoked: `Cancellation`, `Revocation`, its unit stopped, its grant and accept dropped), every id attempted, and a failure is that ticket's local alarm
/// (C-POLL-ISOLATE) while the poll goes on; then `acks[]`, together with the cleanups a stop interrupted (`AckHandler`: a stored record's buffer goes in `DELETE_ORDER`); then the
/// outcomes of the uploads the background worker finished are read (`UploadWorker.collect`: the failure of one is that ticket's local alarm) and every durable sealed record is handed to it (`UploadWorker.hand`; the
/// upload never runs on this thread, C-V241-R1 item 1; a record sealed in this very poll is first stated by the NEXT poll, so its first `PUT` meets the `409` that is retried, alarmed only on every 10th). A failure of the acks or of the listing of the sealed records is an alarm of its own, never the poll's: the next answer
/// repeats both. Last, the collection by ticket lifetime is handed to its own worker (`GcWorker`, never run on this thread) and the outcome of the last one is read, and the listed repositories this host has no mirror of are cloned by a worker of their own (`MirrorFetch`). `desired_agent` and `alarms` belong to the self-update, which is not wired: they are fail-closed stand-ins that succeed when the answer
/// states none of them and FAIL "pending <names>" when it states one, so a statement is never dropped quietly. The cancels go first, and the record path
/// before the stand-ins: their failure does not hold back a revoke that is due or a record that is waiting.
public record HostExtras(Cancellation cancellation,
                         AckHandler acknowledgements,
                         UploadWorker uploads,
                         TicketBytes files,
                         GcWorker collection,
                         MirrorFetch clones,
                         Consumer<TicketAlarm> alarms) implements AnswerExtras {
    public HostExtras(Cancellation cancellation,
                      AckHandler acknowledgements,
                      UploadWorker uploads,
                      TicketBytes files,
                      GcWorker collection,
                      MirrorFetch clones,
                      Consumer<TicketAlarm> alarms) {
        this.cancellation = cancellation;
        this.acknowledgements = acknowledgements;
        this.uploads = uploads;
        this.files = files;
        this.collection = collection;
        this.clones = clones;
        this.alarms = alarms;
        Components.nonNull(this);
    }

    public static AnswerExtras hostExtras(Cancellation cancellation,
                                          AckHandler acknowledgements,
                                          UploadWorker uploads,
                                          TicketBytes files,
                                          GcWorker collection,
                                          MirrorFetch clones,
                                          Consumer<TicketAlarm> alarms) {
        return new HostExtras(cancellation, acknowledgements, uploads, files, collection, clones, alarms);
    }

    @Override
    public Result<Unit> apply(AnswerBody answer) {
        return Result.allOf(answer.cancels().stream().map(this::cancelled).toList())
                     .flatMap(done -> acknowledged(answer))
                     .map(done -> uploads.collect())
                     .flatMap(done -> uploaded())
                     .map(done -> collection.collect())
                     .flatMap(done -> collected())
                     .map(done -> clones.follow(answer.repos()))
                     .flatMap(done -> unstated(answer));
    }

    /// A cancel that cannot be carried out is that ticket's local alarm and never the poll's (C-POLL-ISOLATE); the controller states the cancel
    /// again while the ticket is still reported.
    private Result<Unit> cancelled(TicketId id) {
        return cancellation.cancel(id)
                           .onFailure(cause -> alarms.accept(TicketAlarm.ofTicket("cancel", id, cause)))
                           .fold(cause -> success(unit()),
                                 done -> success(unit()));
    }

    /// FER (degrade forward): a cleanup that fails is alarmed (`ack`, no single ticket: `AckHandler` reports the failures of all its removals at once) and the
    /// poll goes on; the guarantee it earns is that the buffer is only ever left larger, never a record lost, and the next answer repeats the removals
    /// (they are repeatable, `AckCleanupResumableTest`).
    private Result<Unit> acknowledged(AnswerBody answer) {
        return acknowledgements.apply(answer)
                               .onFailure(cause -> alarms.accept(TicketAlarm.ticketAlarm("ack",
                                                                                         Option.none(),
                                                                                         cause)))
                               .fold(cause -> success(unit()),
                                     done -> success(unit()));
    }

    /// FER (degrade forward): the records are listed from the disk and each is handed to the worker on its own, so one that cannot be sent is that ticket's alarm and the others go; the guarantee
    /// is that a record is never deleted unsent (`AckHandler` deletes only a record marked uploaded), so the worst case is a record that stays on the host until a later poll
    /// delivers it. A `409` (the poll has not yet stated the record's hash) is the order PUT-before-poll and heals by itself: no alarm.
    private Result<Unit> uploaded() {
        return SealedHashes.sealedHashes(files)
                           .onFailure(cause -> alarms.accept(TicketAlarm.ticketAlarm("upload",
                                                                                     Option.none(),
                                                                                     cause)))
                           .fold(cause -> success(unit()),
                                 sealed -> sendAll(sealed));
    }

    /// FER (degrade forward): a collection that cannot be handed to its worker is the local alarm `gc` and the poll goes on; the guarantee is a disk left larger, never a ticket lost, and the next
    /// poll hands it again.
    private Result<Unit> collected() {
        return collection.hand()
                         .onFailure(cause -> alarms.accept(TicketAlarm.ticketAlarm("gc",
                                                                                   Option.none(),
                                                                                   cause)))
                         .fold(cause -> success(unit()),
                               done -> success(unit()));
    }

    private Result<Unit> sendAll(List<Sealed> sealed) {
        return Result.allOf(sealed.stream()
                                  .filter(entry -> !files.settled(entry.id()))
                                  .map(entry -> sent(entry.id()))
                                  .toList()).mapToUnit();
    }

    private Result<Unit> sent(TicketId id) {
        return uploads.hand(id)
                      .onFailure(cause -> alarms.accept(TicketAlarm.ofTicket("upload", id, cause)))
                      .fold(cause -> success(unit()),
                            done -> success(unit()));
    }

    private static Result<Unit> unstated(AnswerBody answer) {
        var names = stated(answer);

        return names.isEmpty()
               ? success(unit())
               : AgentError.Pending.pending("answer statements (" + names + ")").result();
    }

    private static String stated(AnswerBody answer) {
        return String.join(", ",
                           Stream.of(named(answer.desiredAgent().isPresent(),
                                           "desired_agent"),
                                     named(!answer.alarms().isEmpty(),
                                           "alarms"))
                                 .filter(name -> !name.isEmpty())
                                 .toList());
    }

    private static String named(boolean present, String name) {
        return present
               ? name
               : "";
    }
}
