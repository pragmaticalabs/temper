package org.pragmatica.temper.v2.agent.adapter;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.function.Consumer;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.agent.upload.RecordUploader;
import org.pragmatica.temper.v2.agent.upload.UploadError;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Unit.unit;


/// The record uploads of the host, run on the background worker and never on the poll thread (C-V241-R1 item 1): an upload takes up to ~183 s (3 attempts of 60 s and their waits) and T = 60 s derives STALE, so the poll
/// that carries a record `hand`s it over and returns, and a later poll `collect`s what the worker finished. At most one upload per ticket is in flight, however many polls pass. The outcomes are read on the poll thread
/// (`collect`), so every alarm is raised there, one consumer thread. FER (degrade forward): a failed upload is that ticket's local alarm and the record stays in the buffer (`AckHandler` deletes only a record marked
/// uploaded), so the guarantee is a record never deleted unsent, delivered by a later poll. A `409` that names no reason, or `not-stated`, is the order PUT-before-poll and heals at the next poll, so it is retried with no alarm, up to the bound: every
/// `UNSTATED_EVERY`th consecutive such `409` of a ticket raises the local alarm `upload-unstated` once and drops the ticket from the retry set (#329 N3); a `409` that names `ticket-sealed` never heals (#453), so it quarantines the record, raises
/// `upload-refused` at once and drops the ticket; any other outcome ends the run. The counts and the set are in memory (a restart starts again).
/// The worker is ONE thread of its own (CTO ruling: one single-thread worker per kind of work, the prepares have another), and each upload is ONE bounded attempt (`RecordUploader`: 30 s, no retry inside), so a hung upload delays the
/// next upload by at most that bound and never a prepare; the next poll hands the record again.
public final class UploadWorker {
    public static final int UNSTATED_EVERY = 10;

    private final RecordUploader uploader;
    private final ExecutorService worker;
    private final Consumer<TicketAlarm> alarms;
    private final Quarantine quarantine;
    private final Map<TicketId, Future<Result<Unit>>> flying = new ConcurrentHashMap<>();
    private final Map<TicketId, Integer> unstated = new ConcurrentHashMap<>();
    private final Set<TicketId> abandoned = ConcurrentHashMap.newKeySet();

    private UploadWorker(RecordUploader uploader,
                         ExecutorService worker,
                         Consumer<TicketAlarm> alarms,
                         Quarantine quarantine) {
        this.uploader = uploader;
        this.worker = worker;
        this.alarms = alarms;
        this.quarantine = quarantine;
    }

    public static UploadWorker uploadWorker(RecordUploader uploader,
                                            ExecutorService worker,
                                            Consumer<TicketAlarm> alarms,
                                            Quarantine quarantine) {
        return new UploadWorker(uploader, worker, alarms, quarantine);
    }

    /// Starts the upload of `id` on the worker unless one is in flight, and returns without waiting for it.
    public Result<Unit> hand(TicketId id) {
        return abandoned.contains(id)
               ? Result.success(unit())
               : handed(id);
    }

    private Result<Unit> handed(TicketId id) {
        return Result.lift(thrown -> UploadError.Unreachable.unreachable(id.value(),
                                                                         Causes.fromThrowable(thrown).message()),
                           (ThrowingFn0<Future<Result<Unit>>>)() -> flying.computeIfAbsent(id,
                                                                                           key -> worker.submit(() -> uploader.upload(key))))
                     .map(_ -> unit());
    }

    /// Reads the outcome of every upload that has finished since the last read, once each, and raises its alarm.
    public Unit collect() {
        flying.entrySet()
              .stream()
              .filter(entry -> entry.getValue()
                                    .isDone())
              .map(Map.Entry::getKey)
              .toList()
              .forEach(this::settled);

        return unit();
    }

    private Unit settled(TicketId id) {
        return Option.option(flying.remove(id))
                     .map(outcome -> read(id, outcome))
                     .or(unit());
    }

    private Unit read(TicketId id, Future<Result<Unit>> outcome) {
        return Result.lift(thrown -> UploadError.Unreachable.unreachable(id.value(),
                                                                         Causes.fromThrowable(thrown).message()),
                           (ThrowingFn0<Result<Unit>>) outcome::get)
                     .flatMap(result -> result)
                     .fold(cause -> failed(id, cause),
                           done -> ended(id));
    }

    private Unit failed(TicketId id, Cause cause) {
        return switch (cause) {
            case UploadError.NotYetStated _ -> conflicted(id, cause);
            case UploadError.TicketSealed _ -> sealed(id, cause);
            default -> refused(id, cause);
        };
    }

    /// #453, C-TEMPER-516-5: the controller named `ticket-sealed`: it sealed the ticket (`LOST(host-unsealed)`, a cancel, a verdict) before the record arrived, and a sealed ticket takes no record, now or later, so the refusal is
    /// permanent. The record moves to the agent's quarantine (`Quarantine`) and is the one alarm, `upload-refused`, naming the controller's seal; the ticket leaves the retry set. The record is no longer a sealed-and-unstored one,
    /// so the `upload-overdue` timer and `result-lost` never see it, and the quarantine's collection (`GcWorker`) lists the alarm until the record is gone. FER (degrade forward): a move that fails is the local alarm `quarantine`,
    /// the ticket stays in the retry set, and the next poll sends, is refused and moves again: the guarantee is a record never deleted, retried at the poll's rate. The set is in memory, so a restart sends once more and finds
    /// the record gone (nothing is sealed there to send).
    private Unit sealed(TicketId id, Cause cause) {
        unstated.remove(id);

        return quarantine.move(id)
                         .fold(failure -> raised("quarantine", id, failure),
                               moved -> refusedForGood(id, cause));
    }

    private Unit refusedForGood(TicketId id, Cause cause) {
        abandoned.add(id);

        return raised("upload-refused", id, cause);
    }

    private Unit conflicted(TicketId id, Cause cause) {
        return unstated.merge(id, 1, Integer::sum) >= UNSTATED_EVERY
               ? abandoned(id, cause)
               : unit();
    }

    /// #329 (v331 N3): a PUT-before-poll `409` heals at the next poll, which states the hash; `UNSTATED_EVERY` in a row mean the controller will never take this record (its row is
    /// sealed, e.g. `LOST(host-unsealed)`: nothing the agent sends changes that). The tenth is the one alarm, and the ticket leaves the retry set: `hand` does not send it again.
    /// The set is in memory, so a restart tries `UNSTATED_EVERY` times more (bounded, never forever); the record stays in the buffer for the GC.
    private Unit abandoned(TicketId id, Cause cause) {
        unstated.remove(id);
        abandoned.add(id);

        return raised("upload-unstated", id, cause);
    }

    private Unit refused(TicketId id, Cause cause) {
        unstated.remove(id);

        return raised("upload", id, cause);
    }

    private Unit ended(TicketId id) {
        unstated.remove(id);

        return unit();
    }

    private Unit raised(String step, TicketId id, Cause cause) {
        alarms.accept(TicketAlarm.ofTicket(step, id, cause));

        return unit();
    }
}
