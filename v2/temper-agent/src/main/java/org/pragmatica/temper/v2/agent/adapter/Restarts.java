package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// The agent's restart storm, seen from its own starts (#378 mechanism 3, ruling C-378(c)). Every start of the process is recorded in
/// `<state dir>/boots.json` (a JSON list of epoch milliseconds, only the starts of the last [#WINDOW] kept, at most [#KEPT]) BEFORE the loop
/// polls, so a loop that dies later in its first poll has already recorded itself and its poll, sent before the part that dies, carries the alarm.
/// The alarm `restart-storm: <n> starts in the last 5 min` is listed in `localAlarms` while [#LIMIT] or more starts are in the last [#WINDOW]; the
/// controller adds the host as its subject. It is computed from the starts and the clock at every poll, no state is cleared: it closes by itself
/// once fewer than [#LIMIT] starts remain in the window, that is [#WINDOW] after the start that made the [#LIMIT]th-latest. A loop that dies BEFORE
/// its first poll sends nothing; that is `host-stale` (60 s of silence), not this alarm.
/// MARKED GUESS: [#LIMIT] = 5 and [#WINDOW] = 5 min. The incident (#378) restarted every ~9 s (5 s `RestartSec` and a few seconds of run), so the
/// alarm opens at its fifth start, about 40 s in; a stable agent never meets it (`temper-update` restarts it once). Starts spaced wider than 75 s
/// apart on average never reach 5 in 5 min: that is a slow loop, and `host-stale` and the ticket backstop still see it.
/// FER (degrade forward) at the log: a log that cannot be read (the starts before are then unknown) or written (this start is then unrecorded for the
/// next one) lists `restart-log-failed: <cause>` for this process's life and the agent runs on; the alarm says the monitor is blind. The guarantee:
/// a broken log is never a quiet "no storm". The next start reads a log it has itself rewritten, so a corrupt file heals at the next start.
/// `RestartStormAlarmTest` pins both.
/// A single memory kill is no storm (temper#567): the unit's `ExecStopPost=` writes systemd's result of each run to `<state dir>/agent-last-stop`, and
/// `agent-oom-killed` is listed for [#WINDOW] after a start that reads `oom-kill` there. FER at that file: absent or unreadable means no alarm, since
/// it only adds a report; the kill is still in the journal.
public record Restarts(List<Instant> boots, Option<String> fault, boolean afterMemoryKill, Clock clock) {
    public static final String STORM = "restart-storm";
    public static final String LOG_FAILED = "restart-log-failed";
    /// The starts in [#WINDOW] that open the alarm.
    public static final int LIMIT = 5;
    public static final Duration WINDOW = Duration.ofMinutes(5);
    static final int KEPT = 256;
    static final String FILE = "boots.json";
    static final String LAST_STOP = "agent-last-stop";
    public static final String OOM_KILLED = "agent-oom-killed";

    public Restarts(List<Instant> boots, Option<String> fault, boolean afterMemoryKill, Clock clock) {
        this.boots = boots;
        this.fault = fault;
        this.afterMemoryKill = afterMemoryKill;
        this.clock = clock;
        Components.nonNull(this);
    }

    /// The starts as given, no log behind them (a source under test, or a host that keeps none).
    public static Restarts restarts(List<Instant> boots, Clock clock) {
        return new Restarts(List.copyOf(boots), none(), false, clock);
    }

    /// This start recorded in `dir`'s log, and the starts the log held before it.
    public static Restarts restarts(Path dir, Clock clock) {
        var now = clock.instant();
        var prior = prior(dir);
        var boots = withThisStart(prior.fold(_ -> List.<Instant> of(), kept -> kept), now);
        var killed = killedForMemory(dir);

        return written(dir, boots).fold(cause -> new Restarts(boots, some(cause.message()), killed, clock),
                                        _ -> new Restarts(boots,
                                                          prior.fold(cause -> some(cause.message()), _ -> none()),
                                                          killed,
                                                          clock));
    }

    private static boolean killedForMemory(Path dir) {
        return HostAdapters.rootedFiles(dir)
                           .find("/" + LAST_STOP)
                           .fold(_ -> false,
                                 text -> text.filter("oom-kill"::equals)
                                             .isPresent());
    }

    /// The local alarms of this poll: the log's failure, and the storm while it holds.
    public List<String> alarms() {
        return Stream.of(fault.stream().map(Restarts::logFailed),
                         storm(recent()),
                         memoryKill())
                     .flatMap(Function.identity())
                     .toList();
    }

    /// Since this process's start, the last of `boots`.
    private Stream<String> memoryKill() {
        return afterMemoryKill && boots.getLast()
                                       .isAfter(clock.instant().minus(WINDOW))
               ? Stream.of(OOM_KILLED + ": systemd ended the run before this one for memory")
               : Stream.empty();
    }

    private long recent() {
        var since = clock.instant().minus(WINDOW);

        return boots.stream()
                    .filter(boot -> boot.isAfter(since))
                    .count();
    }

    private static Stream<String> storm(long recent) {
        return recent >= LIMIT
               ? Stream.of(STORM + ": " + recent + " starts in the last " + WINDOW.toMinutes() + " min")
               : Stream.empty();
    }

    private static String logFailed(String cause) {
        return HostPollSource.oneLine(LOG_FAILED + ": " + cause);
    }

    private static List<Instant> withThisStart(List<Instant> prior, Instant now) {
        var kept = Stream.concat(prior.stream().filter(boot -> boot.isAfter(now.minus(WINDOW))),
                                 Stream.of(now))
                         .toList();

        return kept.subList(Math.max(0, kept.size() - KEPT),
                            kept.size());
    }

    private static Result<List<Instant>> prior(Path dir) {
        return HostAdapters.rootedFiles(dir)
                           .find("/" + FILE)
                           .flatMap(text -> text.map(Restarts::decoded)
                                                .or(success(List.<Instant> of())));
    }

    private static Result<List<Instant>> decoded(String body) {
        return BookStores.MAPPER.readString(body, BootLog.class).map(log -> log.boots()
                                                                               .stream()
                                                                               .map(Instant::ofEpochMilli)
                                                                               .toList());
    }

    /// A sibling moved over the file, so a kill leaves the old log or the new one (as `FileEpochStore`).
    private static Result<Unit> written(Path dir, List<Instant> boots) {
        return BookStores.MAPPER.writeAsString(BootLog.bootLog(boots.stream().map(Instant::toEpochMilli).toList())).flatMap(text -> moved(dir,
                                                                                                                                          text));
    }

    private static Result<Unit> moved(Path dir, String text) {
        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<Path>)() -> Files.move(Files.writeString(Files.createDirectories(dir).resolve(FILE
                                                                                                                     + ".tmp"),
                                                                                 text),
                                                               dir.resolve(FILE),
                                                               StandardCopyOption.ATOMIC_MOVE,
                                                               StandardCopyOption.REPLACE_EXISTING))
                     .mapToUnit();
    }

    /// The file's shape.
    record BootLog(List<Long> boots) {
        static BootLog bootLog(List<Long> boots) {
            return new BootLog(List.copyOf(boots));
        }
    }
}
