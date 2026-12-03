package org.pragmatica.temper.v2.agent.guard;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.memory.MemInfo;
import org.pragmatica.temper.v2.agent.memory.MemoryStat;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;


/// AD2 (D753-755) over the `pinned_uncharged` of AD1 (D740ff), the `reserve` instrument:
///
/// - `uncharged = MemTotal - MemFree - (anon + file + kernel + sock of the root memory.stat) - min(arc_size, arc_cap)`
/// - `pinned_uncharged = uncharged - (uncharged KReclaimable - overlap)`, `uncharged KReclaimable` = meminfo `KReclaimable`
///   less the charged `slab_reclaimable` of the root memory.stat
///
/// Until C17 reads `overlap` the upper bound is used: `pinned_uncharged = uncharged`. Above `reserve` the agent sets `H=0` and
/// raises `reserve-low`; at or below it nothing.
public sealed interface ReserveGuard {
    /// `pinned_uncharged` in bytes. `arcSize` is 0 on a host without ARC.
    static Result<Long> pinnedUncharged(HostFiles files, long arcSize, GuardTerms terms) {
        return Result.all(files.read(HostPath.MEMINFO.path()).flatMap(MemInfo::memInfo),
                          files.read(HostPath.ROOT_MEMORY_STAT.path()).flatMap(MemoryStat::memoryStat))
                     .flatMap((info, root) -> figures(info, root, arcSize, terms));
    }

    /// The alarm condition: strictly above the measured reserve.
    static boolean low(long pinnedUncharged, long reserve) {
        return pinnedUncharged > reserve;
    }

    private static Result<Long> figures(MemInfo info, MemoryStat root, long arcSize, GuardTerms terms) {
        return Result.all(info.field("MemTotal"),
                          info.field("MemFree"),
                          charged(root),
                          unchargedReclaimable(info, root))
                     .map((total, free, charged, reclaimable) -> total - free - charged - Math.min(arcSize,
                                                                                                   terms.arcCap()) - subtracted(reclaimable,
                                                                                                                                terms));
    }

    /// anon + file + kernel + sock of the root cgroup: what the kernel charges to some cgroup.
    private static Result<Long> charged(MemoryStat root) {
        return Result.all(root.field("anon"),
                          root.field("file"),
                          root.field("kernel"),
                          root.field("sock"))
                     .map((anon, file, kernel, sock) -> anon + file + kernel + sock);
    }

    /// May be below zero (a skew between the two reads): `subtracted` clamps it, and with `overlap >= 0` (`GuardTerms`) its one
    /// clamp covers this case, so there is no second clamp here.
    private static Result<Long> unchargedReclaimable(MemInfo info, MemoryStat root) {
        return Result.all(info.field("KReclaimable"),
                          root.field("slab_reclaimable"))
                     .map((all, charged) -> all - charged);
    }

    /// What `pinned_uncharged` takes off for the uncharged reclaimable bytes: all of it less `overlap`; nothing while `overlap`
    /// is unknown. Marked guess: an `overlap` above the reclaimable bytes subtracts nothing, and neither does a reclaimable
    /// figure below zero (a skew between the reads must not add bytes): `max(0, reclaimable - overlap)` with `overlap >= 0`.
    private static long subtracted(long reclaimable, GuardTerms terms) {
        return terms.overlap()
                    .map(overlap -> Math.max(0, reclaimable - overlap))
                    .or(0L);
    }

    record unused() implements ReserveGuard {}
}
