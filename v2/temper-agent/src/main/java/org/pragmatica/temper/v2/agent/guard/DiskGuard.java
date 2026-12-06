package org.pragmatica.temper.v2.agent.guard;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.DiskProbe;


/// AD9 (D936, C-AD9-FS): the agent refuses offers while `disk_free < disk_floor`, over EVERY filesystem a job or the agent writes to
/// (`GuardTerms`: the workspace and the extra roots). A refusal guard, not an admission model: it changes no `H` and raises no alarm.
public sealed interface DiskGuard {
    static boolean low(long diskFree, long diskFloor) {
        return diskFree < diskFloor;
    }

    /// The least free bytes over the filesystems of the terms' roots, each filesystem read once (roots with one `st_dev` are one
    /// filesystem; the first of them is the one asked). Any root whose device or free bytes cannot be read makes the answer `0`.
    /// Recovery strategy FER (degrade forward): a filesystem that was not read is treated as full, so the agent refuses new offers
    /// (`disk-low`) and keeps polling and running its jobs; the read never fails the poll and never reads as room. The tests in
    /// `HostBookRefusesOnEveryWriteRootTest` pin each failing read to the refusal.
    static long free(DiskProbe disk, GuardTerms terms) {
        return representatives(disk,
                               roots(terms)).flatMap(paths -> frees(disk, paths))
                              .fold(_ -> 0L, DiskGuard::least);
    }

    private static List<String> roots(GuardTerms terms) {
        return Stream.concat(Stream.of(terms.workspace()),
                             terms.extraRoots().stream())
                     .toList();
    }

    private static Result<List<String>> representatives(DiskProbe disk, List<String> roots) {
        return Result.allOf(roots.stream()
                                 .map(root -> disk.device(root)
                                                  .map(device -> Map.entry(device, root)))
                                 .toList()).map(DiskGuard::firstOfEach);
    }

    private static List<String> firstOfEach(List<Map.Entry<Long, String>> onDevices) {
        return onDevices.stream()
                        .collect(Collectors.toMap(Map.Entry::getKey,
                                                  Map.Entry::getValue,
                                                  (first, later) -> first,
                                                  LinkedHashMap::new))
                        .values()
                        .stream()
                        .toList();
    }

    private static Result<List<Long>> frees(DiskProbe disk, List<String> paths) {
        return Result.allOf(paths.stream().map(disk::freeBytes).toList());
    }

    private static long least(List<Long> frees) {
        return frees.stream()
                    .mapToLong(Long::longValue)
                    .min()
                    .orElse(0L);
    }

    record unused() implements DiskGuard {}
}
