package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.gc.GcAlarm;
import org.pragmatica.temper.v2.agent.gc.GcPlan;
import org.pragmatica.temper.v2.agent.gc.GcQuarantined;
import org.pragmatica.temper.v2.agent.gc.GcTarget;
import org.pragmatica.temper.v2.agent.gc.GcTicket;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.agent.upload.UploadError;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The collection by ticket lifetime (WP6, C-S4H-GC-POM item 1, #258 C-V2-GC-LIMITS), run on a background worker and never on the poll thread: deleting a workspace with its Maven repository is thousands of files, and T = 60 s derives
/// STALE. Each poll `collect`s what the worker finished and `hand`s a new collection unless one is in flight: the tickets are read from the live layout (`GcTickets`: acknowledged, unsettled, and the workspaces and out directories no ticket owns, each dated by itself), planned (`GcPlan`) and removed (`GcRun`: for each ticket its out directory `out/<id>` first, its workspace `ws/<id>` second and its `tickets/<id>` last, so a crash between them leaves an orphan workspace, which the next collection reads as such (and its out directory goes with it); a symlinked workspace is unlinked, never followed).
/// A ticket goes [GcPlan#TICKET_LIFE] after it was born whatever it holds, so no state keeps a directory for ever; the one thing that is lost with it is a sealed record the controller never stored, the only copy of a result, and that is
/// alarmed twice, `upload-overdue` after [GcPlan#T_UPLOAD] and `result-lost` at the collection, each once per process (the alarm sink keeps it on the poll's `localAlarms`). FER (degrade forward): a collection that fails is the local alarm
/// `gc`: a refused name deletes nothing (`GcRun` checks every name first) and the next poll collects again. The worker is ONE thread of its own, one per kind of work.
public final class GcWorker {
    /// How long a workspace is kept after the acknowledgement. Nothing reads it after that: the reports and the log are in the uploaded archive. While it is there the
    /// kernel keeps the inodes of its files, about 35 MB each, in `temper.slice` and in no booking (temper#582, `SlabWatch`). It holds for every verdict: the acknowledgement
    /// deletes the record, so the disk does not say which one it was. [guess: half an hour; settle: CTO]
    public static final Duration KEEP = Duration.ofMinutes(30);
    private static final String COLLECTION = "gc";

    private final Path root;
    private final TicketFiles tickets;
    private final ExecutorService worker;
    private final Clock clock;
    private final Consumer<TicketAlarm> alarms;
    private final Map<String, Future<Result<List<TicketAlarm>>>> flying = new ConcurrentHashMap<>();
    private final Set<String> alarmed = ConcurrentHashMap.newKeySet();

    private GcWorker(Path root,
                     TicketFiles tickets,
                     ExecutorService worker,
                     Clock clock,
                     Consumer<TicketAlarm> alarms) {
        this.root = root;
        this.tickets = tickets;
        this.worker = worker;
        this.clock = clock;
        this.alarms = alarms;
    }

    /// The collector over the agent's own reading of `tickets/` (`DiskTickets`): it reads the listing of the poll that handed it the work, and a ticket proven settled is not read again (#258).
    public static GcWorker gcWorker(Path root,
                                    TicketFiles tickets,
                                    ExecutorService worker,
                                    Clock clock,
                                    Consumer<TicketAlarm> alarms) {
        return new GcWorker(root, tickets, worker, clock, alarms);
    }

    /// Starts a collection on the worker unless one is in flight, and returns without waiting for it.
    public Result<Unit> hand() {
        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<Future<Result<List<TicketAlarm>>>>)() -> flying.computeIfAbsent(COLLECTION,
                                                                                                        key -> worker.submit(this::collection)))
                     .map(_ -> unit());
    }

    /// Reads the outcome of a collection that has finished since the last read, once, and raises its alarm.
    public Unit collect() {
        return Option.option(flying.get(COLLECTION))
                     .filter(Future::isDone)
                     .map(this::settled)
                     .or(unit());
    }

    private Result<List<TicketAlarm>> collection() {
        return read().flatMap(this::withOrphans)
                   .flatMap(tickets -> GcTickets.quarantined(root.resolve("quarantine")).flatMap(held -> collected(tickets,
                                                                                                                   held)));
    }

    private Result<List<GcTicket>> read() {
        return GcTickets.read(root.resolve("tickets"), tickets);
    }

    /// The alarms first (computed from what is on the disk before anything goes), each raised once per process: `upload-overdue` and `result-lost` are facts about a ticket that stay true on every later collection. A deletion
    /// that fails is one more alarm, `gc`, so the alarms of this collection are never lost to it.
    private Result<List<TicketAlarm>> collected(List<GcTicket> tickets, List<GcQuarantined> held) {
        var now = clock.instant();
        var targets = Stream.concat(GcPlan.plan(now, KEEP, tickets).stream(),
                                    GcPlan.quarantine(now, held).stream())
                            .toList();

        return GcAlarmRecords.pending(root)
                             .flatMap(recovered -> owed(recovered,
                                                        GcPlan.alarms(now, tickets)))
                             .flatMap(owing -> deleted(owing,
                                                       targets,
                                                       refusals(GcPlan.refused(now, held))));
    }

    /// The alarms due that no record holds yet are made durable here, BEFORE anything is deleted: a failure to record one stops the collection (the `gc` alarm, the next poll tries again), so no deletion can outrun its alarm.
    private Result<List<GcAlarm>> owed(List<GcAlarm> recovered, List<GcAlarm> due) {
        var fresh = due.stream()
                       .filter(alarm -> !recovered.contains(alarm) && !alarmed.contains(GcAlarmRecords.key(alarm)))
                       .toList();

        return GcAlarmRecords.persisted(root, fresh).map(_ -> Stream.concat(recovered.stream(),
                                                                            fresh.stream())
                                                                    .toList());
    }

    /// C-TEMPER-516-5: the alarm of a record still in quarantine is raised by EVERY collection (`Failures` lists it while it is raised again), so it ends when the record leaves.
    private static List<TicketAlarm> refusals(List<GcQuarantined> held) {
        return held.stream()
                   .flatMap(record -> TicketId.ticketId(record.id()).fold(cause -> Stream.<TicketAlarm> empty(),
                                                                          id -> Stream.of(TicketAlarm.ofTicket("upload-refused",
                                                                                                               id,
                                                                                                               UploadError.TicketSealed.ticketSealed(record.id())))))
                   .toList();
    }

    private Result<List<TicketAlarm>> deleted(List<GcAlarm> owing, List<GcTarget> targets, List<TicketAlarm> refusals) {
        var raised = owing.stream()
                          .filter(alarm -> alarmed.add(GcAlarmRecords.key(alarm)))
                          .map(GcWorker::alarmOf)
                          .toList();
        var listed = Stream.concat(raised.stream(), refusals.stream()).toList();

        return GcRun.run(root, targets).fold(cause -> success(Stream.concat(listed.stream(),
                                                                            Stream.of(TicketAlarm.ticketAlarm(COLLECTION,
                                                                                                              Option.none(),
                                                                                                              cause)))
                                                                    .toList()),
                                             done -> success(listed));
    }

    private static TicketAlarm alarmOf(GcAlarm alarm) {
        return TicketAlarm.ticketAlarm(alarm.kind().step(),
                                       TicketId.ticketId(alarm.ticket()).fold(cause -> Option.<TicketId> none(),
                                                                              Option::some),
                                       alarm.kind().cause());
    }

    private Result<List<GcTicket>> withOrphans(List<GcTicket> tickets) {
        return GcTickets.orphans(root.resolve("ws"),
                                 tickets)
                        .flatMap(workspaces -> withOutputs(Stream.concat(tickets.stream(),
                                                                         workspaces.stream()).toList()));
    }

    private Result<List<GcTicket>> withOutputs(List<GcTicket> known) {
        return GcTickets.orphans(root.resolve("out"),
                                 known)
                        .flatMap(outputs -> withJobs(Stream.concat(known.stream(),
                                                                   outputs.stream()).toList()));
    }

    /// The job directories no ticket owns (#471): a crash after `jobs/<id>` was made and before its workspace was leaves one, dated by itself like an orphan workspace.
    private Result<List<GcTicket>> withJobs(List<GcTicket> known) {
        return GcTickets.orphans(root.resolve("jobs"),
                                 known)
                        .map(dirs -> Stream.concat(known.stream(),
                                                   dirs.stream())
                                           .toList());
    }

    private Unit settled(Future<Result<List<TicketAlarm>>> outcome) {
        flying.remove(COLLECTION);

        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<Result<List<TicketAlarm>>>) outcome::get)
                     .flatMap(result -> result)
                     .fold(this::raised, this::delivered);
    }

    private Unit delivered(List<TicketAlarm> alarms) {
        alarms.forEach(this.alarms);
        alarms.forEach(this::recordRemoved);

        return unit();
    }

    private Unit recordRemoved(TicketAlarm alarm) {
        return alarm.ticket()
                    .map(ticket -> GcAlarmRecords.removed(root,
                                                          alarm.step(),
                                                          ticket.value()))
                    .or(unit());
    }

    private Unit raised(Cause cause) {
        alarms.accept(TicketAlarm.ticketAlarm(COLLECTION, Option.none(), cause));

        return unit();
    }
}
