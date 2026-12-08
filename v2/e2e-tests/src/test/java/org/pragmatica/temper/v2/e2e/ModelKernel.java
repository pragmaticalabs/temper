package org.pragmatica.temper.v2.e2e;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.mutate.CgroupFs;

/// The kernel edge of the real mutation driver, and only that: the unit's cgroup subtree (delegation, `cgroup.procs`, `memory.max`, `cgroup.kill`, the counters) and `oom_score_adj` below 0, neither of which an unprivileged
/// build host gives a test (`echo -700 > /proc/self/oom_score_adj` is refused for the build user). A cgroup must be created before a file in it is written, a second create is refused, and the counters read as an idle
/// build: no CPU worth a bound, no OOM. Everything else the driver does is the production code's.
final class ModelKernel implements CgroupFs {
    private final Set<String> created = new HashSet<>(Set.of(""));
    private final Map<String, String> files = new HashMap<>();

    @Override
    public synchronized Result<Unit> create(String cgroup) {
        return created.add(cgroup)
               ? Result.success(Unit.unit())
               : Causes.cause("EEXIST " + cgroup).result();
    }

    @Override
    public synchronized Result<Unit> write(String cgroup, String file, String text) {
        if (!created.contains(cgroup)) {
            return Causes.cause("ENOENT " + cgroup).result();
        }

        files.put(cgroup + "/" + file, text);
        return Result.success(Unit.unit());
    }

    @Override
    public synchronized Result<Option<String>> find(String cgroup, String file) {
        return Result.success(switch (file) {
            case "cpu.stat" -> Option.some("usage_usec 100000\nuser_usec 60000\nsystem_usec 40000\n");
            case "memory.events.local" -> Option.some("oom_kill 0\noom 0\n");
            default -> Option.option(files.get(cgroup + "/" + file));
        });
    }

    @Override
    public Result<Unit> writeProc(long pid, String file, String text) {
        return Result.success(Unit.unit());
    }
}
