package org.pragmatica.temper.v2.agent.window;

import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;


/// I-W1 (C-364, C-398, order): a seal reads exactly ONE snapshot of the job unit's own `memory.events`, the copy the unit made when its end state was reached (`ExecStopPost`, `UnitArgv`), and is ordered after it by an EVENT, never by
/// elapsed time: the seal calls this only once the unit has settled (`UnitSettle`: ActiveState `inactive` or `failed`, which systemd reaches only after `ExecStopPost` returned, or the unit gone), so a copy that is not there then is not
/// coming and is the named cause `COPY_MISSING`, never a silent `unreadable` and never a wait on a clock. There is no live read of the job unit's cgroup and no zero: a missing snapshot is that cause, never a figure. The isolated
/// run's slice (`iso`) is still read live, as it was: no copy of it exists.
public record OwnSnapshot(WindowReader reader) {
    /// The stable name of the cause "the copy is missing although the unit's end state was reached" (#392 types it).
    public static final String COPY_MISSING = "own-memory copy missing after the unit's end state";

    public OwnSnapshot(WindowReader reader) {
        this.reader = reader;
        Components.nonNull(this);
    }

    public static OwnSnapshot ownSnapshot(WindowReader reader) {
        return new OwnSnapshot(reader);
    }

    /// The seal must wait: the unit has not reached its end state yet (`UnitSettle`), so its copy cannot be there.
    public record Pending(String unit, String message) implements Cause {
        public Pending(String unit, String message) {
            this.unit = unit;
            this.message = message;
            Components.nonNull(this);
        }

        public static Pending pending(String unit, String state) {
            return new Pending(unit,
                               "The unit has not reached its end state yet, so its copy of memory.events is not there: " + unit
                              + " is " + state);
        }
    }

    /// The run's own counters: the job unit's from the copy at the host path `copy`, plus the iso slices' (live). Called only after the unit settled.
    public Result<EventCounts> read(String copy, List<String> iso) {
        return job(copy).flatMap(counts -> live(iso).map(counts::plus));
    }

    private Result<EventCounts> live(List<String> iso) {
        return iso.isEmpty()
               ? Result.success(EventCounts.eventCounts(0, 0))
               : reader.ownEvents(iso);
    }

    private Result<EventCounts> job(String copy) {
        return reader.files()
                     .find(copy)
                     .flatMap(found -> found.fold(() -> missing(copy),
                                                  OwnSnapshot::counted));
    }

    private static Result<EventCounts> missing(String copy) {
        return HostError.Unreadable.unreadable(copy, COPY_MISSING).<EventCounts> result();
    }

    /// The `oom_kill` of the job unit's own `memory.events` copy at the host path `copy`, `none` when the copy is not there or fits no grammar (never 0 for a figure that was not read). The one reader of that copy for the record's
    /// sizing figures (I-W1: no other class names the file).
    public static Option<Long> oomKills(HostFiles files, String copy) {
        return HostText.findCaptured(files, HostPath.CGROUP_MEMORY_EVENTS, copy)
                       .flatMap(found -> found.fold(() -> Result.success(Option.<Long> none()),
                                                    table -> EventCounts.eventCounts(table).map(counts -> Option.some(counts.oomKill()))))
                       .fold(_ -> Option.<Long> none(),
                             read -> read);
    }

    private static Result<EventCounts> counted(String text) {
        return HostText.captured(HostPath.CGROUP_MEMORY_EVENTS, text).flatMap(EventCounts::eventCounts);
    }
}
