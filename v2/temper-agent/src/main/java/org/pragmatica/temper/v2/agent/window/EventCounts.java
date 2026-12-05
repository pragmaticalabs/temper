package org.pragmatica.temper.v2.agent.window;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.ByteCounts;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The two counters of a `memory.events` file that AD5a reads: `oom_kill` (`k`) and `oom` (`o`). Every other key is ignored.
/// The file is read against its grammar (`memory.events`, `memory.events.local`): both counters are required there.
public record EventCounts(long oomKill, long oom) {
    public EventCounts(long oomKill, long oom) {
        this.oomKill = oomKill;
        this.oom = oom;
        Components.nonNull(this);
        ByteCounts.check(EventCounts.class, oomKill, oom).unwrap();
    }

    public static EventCounts eventCounts(long oomKill, long oom) {
        return new EventCounts(oomKill, oom);
    }

    public static Result<EventCounts> eventCounts(HostTable table) {
        return Result.all(table.plain("oom_kill"),
                          table.plain("oom"))
                     .map(EventCounts::eventCounts);
    }

    /// The events file of the named cgroup (`memory.events` or `memory.events.local`), read against its grammar.
    public static Result<EventCounts> eventCounts(HostFiles files, HostPath file, String cgroup) {
        return HostText.read(files, file, cgroup).flatMap(EventCounts::eventCounts);
    }

    /// Both counters added, for a run whose own subtree is more than one cgroup.
    public EventCounts plus(EventCounts other) {
        return eventCounts(oomKill + other.oomKill, oom + other.oom);
    }
}
