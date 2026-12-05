package org.pragmatica.temper.v2.agent.memory;

import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The boot check of the cgroup2 mount (N1, C-F216-1): the agent reads `memory.events` as the hierarchical counters, and a cgroup2 mount
/// carrying `memory_localevents` makes that file count the cgroup alone, so the window would miss a descendant's OOM kill. The check
/// reads `/proc/self/mountinfo` through the host-read seam and refuses on that option, and on a mountinfo that cannot confirm the mount is
/// clean (no cgroup2 line, unreadable, absent, malformed): an unconfirmed mount is a refusal, never a pass. It runs once, before the
/// first poll; a remount after boot is not seen (the agent restarts with the host).
public sealed interface CgroupMount {
    String CGROUP2 = "cgroup2";
    String LOCAL_EVENTS = "memory_localevents";

    /// The reason the agent will not start, naming the option.
    record Refused(String reason, String message) implements Cause {
        public Refused(String reason, String message) {
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<Refused, String> FACTORY = Causes.forOneValue("The cgroup2 mount is not confirmed free of memory_localevents (memory.events would count a cgroup alone): %s",
                                                                       Refused::new);

        public static Refused refused(String reason) {
            return FACTORY.apply(reason);
        }
    }

    static Result<Unit> checked(HostFiles files) {
        return HostText.read(files, HostPath.PROC_SELF_MOUNTINFO)
                       .flatMap(table -> table.names(CGROUP2))
                       .mapError(cause -> Refused.refused(cause.message()))
                       .flatMap(CgroupMount::withoutLocalEvents);
    }

    private static Result<Unit> withoutLocalEvents(List<String> options) {
        return options.contains(LOCAL_EVENTS)
               ? Refused.refused("a cgroup2 mount carries it").result()
               : success(unit());
    }

    record unused() implements CgroupMount {}
}
