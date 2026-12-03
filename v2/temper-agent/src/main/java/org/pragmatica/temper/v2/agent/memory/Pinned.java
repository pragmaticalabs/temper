package org.pragmatica.temper.v2.agent.memory;

import org.pragmatica.lang.Result;


/// IA'' (D567): the bytes an OOM can leave in a cgroup.
public sealed interface Pinned {
    static Result<Long> pinned(long current, MemoryStat stat) {
        return Result.success(0L);
    }

    record unused() implements Pinned {}
}
