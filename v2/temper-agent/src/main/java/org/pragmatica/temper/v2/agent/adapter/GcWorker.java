package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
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
import org.pragmatica.temper.v2.agent.gc.GcPlan;
import org.pragmatica.temper.v2.agent.gc.GcTicket;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;

import static org.pragmatica.lang.Unit.unit;


/// The collection by ticket lifetime (WP6, C-S4H-GC-POM item 1), run on a background worker and never on the poll thread: deleting a workspace with its Maven repository is thousands of files, and T = 60 s derives
/// STALE. Each poll `collect`s what the worker finished and `hand`s a new collection unless one is in flight: the tickets are read from the live layout (`GcTickets`, an orphan workspace dated by itself), planned (`GcPlan`, a workspace [#KEEP]
/// after the acknowledgement, the ticket directory seven days after it) and removed (`GcRun`: for each ticket its out directory `out/<id>` first, its workspace `ws/<id>` second and its `tickets/<id>` last, so a crash between them leaves an orphan workspace, which the next collection reads as such (and its out directory goes with it); a symlinked workspace is unlinked, never followed). FER (degrade forward): a collection that fails is the local alarm
/// `gc` and nothing else: a refused name deletes nothing (`GcRun` checks every name first) and the next poll collects again, so the guarantee is a disk that is only ever left larger, never a ticket's record
/// lost (the targets are the ticket's out directory, its workspace and its directory, after the controller stored its record). The worker is ONE thread of its own, one per kind of work.
public final class GcWorker {
    /// How long a workspace is kept after the acknowledgement. [guess: six hours, the figure the collector's tests have always used; settle: CTO]
    public static final Duration KEEP = Duration.ofHours(6);
    private static final String COLLECTION = "gc";

    private final Path root;
    private final Option<TicketFiles> tickets;
    private final ExecutorService worker;
    private final Clock clock;
    private final Consumer<TicketAlarm> alarms;
    private final Map<String, Future<Result<Unit>>> flying = new ConcurrentHashMap<>();

    private GcWorker(Path root,
                     Option<TicketFiles> tickets,
                     ExecutorService worker,
                     Clock clock,
                     Consumer<TicketAlarm> alarms) {
        this.root = root;
        this.tickets = tickets;
        this.worker = worker;
        this.clock = clock;
        this.alarms = alarms;
    }

    public static GcWorker gcWorker(Path root, ExecutorService worker, Clock clock, Consumer<TicketAlarm> alarms) {
        return new GcWorker(root, Option.none(), worker, clock, alarms);
    }

    /// The collector over the agent's own reading of `tickets/` (`DiskTickets`): it reads the listing of the poll that handed it the work, and a ticket proven settled is not read again (#258).
    public static GcWorker gcWorker(Path root,
                                    TicketFiles tickets,
                                    ExecutorService worker,
                                    Clock clock,
                                    Consumer<TicketAlarm> alarms) {
        return new GcWorker(root, Option.some(tickets), worker, clock, alarms);
    }

    /// Starts a collection on the worker unless one is in flight, and returns without waiting for it.
    public Result<Unit> hand() {
        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<Future<Result<Unit>>>)() -> flying.computeIfAbsent(COLLECTION,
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

    private Result<Unit> collection() {
        return read().flatMap(this::withOrphans)
                   .flatMap(tickets -> GcRun.run(root,
                                                 GcPlan.plan(clock.instant(),
                                                             KEEP,
                                                             tickets)));
    }

    private Result<List<GcTicket>> read() {
        return tickets.map(known -> GcTickets.read(root.resolve("tickets"),
                                                   known))
                      .or(() -> GcTickets.read(root.resolve("tickets")));
    }

    private Result<List<GcTicket>> withOrphans(List<GcTicket> tickets) {
        return GcTickets.orphans(root.resolve("ws"),
                                 tickets)
                        .map(orphans -> Stream.concat(tickets.stream(),
                                                      orphans.stream())
                                              .toList());
    }

    private Unit settled(Future<Result<Unit>> outcome) {
        flying.remove(COLLECTION);

        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<Result<Unit>>) outcome::get)
                     .flatMap(result -> result)
                     .fold(this::raised,
                           done -> unit());
    }

    private Unit raised(Cause cause) {
        alarms.accept(TicketAlarm.ticketAlarm(COLLECTION, Option.none(), cause));

        return unit();
    }
}
