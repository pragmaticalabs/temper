package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;

import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.memory.MemoryStat;
import org.pragmatica.temper.v2.agent.seam.HostFiles;


/// The alarm `slab-high`: the reclaimable kernel memory (inodes, directory entries) charged to `temper.slice` (temper#582). A kept workspace leaves
/// about 35 MB of it behind, charged to no job and in no booking, and neither `H` nor `reserve-low` counts it. The kernel does not free all of it before it kills:
/// with the slice's page cache gone, a process was killed while 106 of 130 MB were left. It is listed in `localAlarms` and never lowers `H`.
/// [#LIMIT]: measured 2026-12-23, at most 28 tickets end on a host in the half hour a workspace is kept (`GcWorker.KEEP`), 28 x 35 MB, and running jobs with their
/// checkouts hold up to 0.4 GiB: 1.4 GiB. [guess: 2 GiB, half as much again; settle: the first week's figures]
/// FER (degrade forward): a `memory.stat` that cannot be read lists nothing here, since the headroom is read from the same file and lists `headroom-unknown`.
public sealed interface SlabWatch {
    String SLAB_HIGH = "slab-high";
    long LIMIT = 2L<< 30;

    static List<String> alarms(HostFiles files) {
        return MemoryStat.memoryStat(files, Cgroups.QUEUE)
                         .flatMap(stat -> stat.field("slab_reclaimable"))
                         .fold(_ -> List.of(),
                               SlabWatch::listed);
    }

    private static List<String> listed(long slab) {
        return slab >= LIMIT
               ? List.of(SLAB_HIGH + ": " + (slab >> 20) + " MiB of kernel memory in " + Cgroups.QUEUE)
               : List.of();
    }

    record unused() implements SlabWatch {}
}
