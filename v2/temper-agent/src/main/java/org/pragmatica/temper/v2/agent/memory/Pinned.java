package org.pragmatica.temper.v2.agent.memory;

import org.pragmatica.lang.Result;


/// IA'' (D567): the bytes an OOM can leave in a cgroup,
/// `pinned(cg) = memory.current - (active_file + inactive_file - file_dirty - file_writeback) - slab_reclaimable`.
/// The file term is the sum of the two file LRUs less the pages that cannot be dropped until written (dirty, writeback), so
/// those stay pinned; mlocked and shared-memory pages are in neither LRU, so they stay pinned too (D575-577).
public sealed interface Pinned {
    static Result<Long> pinned(long current, MemoryStat stat) {
        return Result.all(stat.field("active_file"),
                          stat.field("inactive_file"),
                          stat.field("file_dirty"),
                          stat.field("file_writeback"),
                          stat.field("slab_reclaimable"))
                     .map((active, inactive, dirty, writeback, slab) -> current - (active + inactive - dirty - writeback) - slab);
    }

    record unused() implements Pinned {}
}
