package org.pragmatica.temper.v2.agent.window;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;

/// The two counters of a `memory.events` file that AD5a reads: `oom_kill` (`k`) and `oom` (`o`). Every other key is ignored.
public record EventCounts(long oomKill, long oom) {
    private static final String WHAT = "memory.events";

    public EventCounts(long oomKill, long oom) {
        this.oomKill = oomKill;
        this.oom = oom;
        Components.nonNull(this);
    }

    public static EventCounts counts(long oomKill, long oom) {
        return new EventCounts(oomKill, oom);
    }

    public static Result<EventCounts> eventCounts(String text) {
        return CounterText.table(WHAT, text)
                          .flatMap(table -> Result.all(HostText.field(WHAT, table, "oom_kill"),
                                                       HostText.field(WHAT, table, "oom"))
                                                  .map(EventCounts::counts));
    }

    public static EventCounts sum(List<EventCounts> parts) {
        return counts(parts.stream().mapToLong(EventCounts::oomKill).sum(),
                      parts.stream().mapToLong(EventCounts::oom).sum());
    }
}
