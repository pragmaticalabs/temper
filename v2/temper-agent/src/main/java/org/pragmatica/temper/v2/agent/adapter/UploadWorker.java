package org.pragmatica.temper.v2.agent.adapter;

import java.util.Map;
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
/// uploaded), so the guarantee is a record never deleted unsent, delivered by a later poll. A `409` is the order PUT-before-poll and heals by itself, so it is retried with no alarm, up to the bound: every
/// `UNSTATED_EVERY`th consecutive `409` of a ticket raises the local alarm `upload-unstated`, the retry going on; any other outcome ends the run. The counts are in memory (a restart starts again).
/// The worker is ONE thread (the CTO's reading of "ONE background worker"), shared with the source preparations: uploads and prepares are serialised, and a hung upload shows as one stuck worker. KNOWN CASE: a prepare queued behind uploads
/// waits for them (an upload is up to ~183 s) while its deadline (`AgentSeams.PREPARE_DEADLINE`, 10 min) runs from `begin`, so enough hung uploads ahead of it expire it as `LOST(start-failed)`; the pool that would remove the case is not used.
public final class UploadWorker {
    public static final int UNSTATED_EVERY = 10;

    private final RecordUploader uploader;
    private final ExecutorService worker;
    private final Consumer<TicketAlarm> alarms;
    private final Map<TicketId, Future<Result<Unit>>> flying = new ConcurrentHashMap<>();
    private final Map<TicketId, Integer> unstated = new ConcurrentHashMap<>();

    private UploadWorker(RecordUploader uploader, ExecutorService worker, Consumer<TicketAlarm> alarms) {
        this.uploader = uploader;
        this.worker = worker;
        this.alarms = alarms;
    }

    public static UploadWorker uploadWorker(RecordUploader uploader,
                                            ExecutorService worker,
                                            Consumer<TicketAlarm> alarms) {
        return new UploadWorker(uploader, worker, alarms);
    }

    /// Starts the upload of `id` on the worker unless one is in flight, and returns without waiting for it.
    public Result<Unit> hand(TicketId id) {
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
        return cause instanceof UploadError.NotYetStated
               ? conflicted(id, cause)
               : refused(id, cause);
    }

    private Unit conflicted(TicketId id, Cause cause) {
        return unstated.merge(id, 1, Integer::sum) % UNSTATED_EVERY == 0
               ? raised("upload-unstated", id, cause)
               : unit();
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
