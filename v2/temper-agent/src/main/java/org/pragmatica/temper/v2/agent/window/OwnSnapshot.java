package org.pragmatica.temper.v2.agent.window;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// I-W1 (C-364, order): a seal reads exactly ONE snapshot of the job unit's own `memory.events`, the copy the unit made after its main process ended (`ExecStopPost`, `UnitArgv`), and is ordered after it. The seal cannot
/// run until the copy exists: while it does not and `BOUND` has not passed since the main process ended, the answer is `Pending` (the seal is not made; the poll asks again). Once `BOUND` has passed with no copy the answer is
/// `Unreadable` (the seal makes an `unreadable` window). There is no live read of the job unit's cgroup and no zero: a missing snapshot is one of those two answers, never a figure.
///
/// The wait is counted from the unit's own `ExecMainExitTimestamp` against this clock, both of the host, so an agent that restarts while a seal waits loses nothing: the next poll reads the same two facts again and the same
/// copy. BOUND: MARKED GUESS, 10 s. The host case (#364 B, job `2hglvazrucsg`) had the copy 2.6 s after the end; `ExecStopPost` is a `cp` of a file of a few hundred bytes that runs after Maven's JVM has gone, so 10 s is
/// about four times the one observation. A `cp` that failed (`-` prefix, failure ignored) costs a job's seal this much, no more. The isolated run's slice (`iso`) is still read live, as it was: no copy of it exists.
public record OwnSnapshot(WindowReader reader, Clock clock) {
    public static final Duration BOUND = Duration.ofSeconds(10);

    public OwnSnapshot(WindowReader reader, Clock clock) {
        this.reader = reader;
        this.clock = clock;
        Components.nonNull(this);
    }

    public static OwnSnapshot ownSnapshot(WindowReader reader, Clock clock) {
        return new OwnSnapshot(reader, clock);
    }

    /// The seal must wait: the unit's copy is not there and its bound has not passed.
    public record Pending(String copy, String message) implements Cause {
        public Pending(String copy, String message) {
            this.copy = copy;
            this.message = message;
            Components.nonNull(this);
        }

        public static Pending pending(String copy) {
            return new Pending(copy, "The unit's copy of its memory.events is not there yet: " + copy);
        }
    }

    /// The run's own counters: the job unit's from the copy at the host path `copy`, plus the iso slices' (live). `endedAt` is the unit's main exit, none when the unit has none (then no copy will come).
    public Result<EventCounts> read(String copy, List<String> iso, Option<UtcInstant> endedAt) {
        return job(copy, endedAt).flatMap(counts -> live(iso).map(counts::plus));
    }

    private Result<EventCounts> live(List<String> iso) {
        return iso.isEmpty()
               ? Result.success(EventCounts.eventCounts(0, 0))
               : reader.ownEvents(iso);
    }

    private Result<EventCounts> job(String copy, Option<UtcInstant> endedAt) {
        return reader.files()
                     .find(copy)
                     .flatMap(found -> found.fold(() -> missing(copy, endedAt),
                                                  OwnSnapshot::counted));
    }

    private Result<EventCounts> missing(String copy, Option<UtcInstant> endedAt) {
        return waiting(endedAt)
               ? Pending.pending(copy).<EventCounts> result()
               : HostError.Unreadable.unreadable(copy,
                                                 "no copy of the unit's memory.events within " + BOUND.toSeconds()
                                                + " s of its end")
                                     .<EventCounts> result();
    }

    private boolean waiting(Option<UtcInstant> endedAt) {
        return endedAt.map(ended -> clock.instant()
                                         .isBefore(ended.value().plus(BOUND)))
                      .or(false);
    }

    private static Result<EventCounts> counted(String text) {
        return HostText.captured(HostPath.CGROUP_MEMORY_EVENTS, text).flatMap(EventCounts::eventCounts);
    }
}
