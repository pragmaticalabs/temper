package org.pragmatica.temper.v2.agent.guard;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.ByteCounts;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;

import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// AD2 (D749-752): at every poll the agent reads `zfs_arc_max` and `arcstats size`. A ZFS host whose parameter is 0
/// (unlimited) or above `arc_cap` drives `H=0` and the alarm `arc-uncapped`. `size` above the cap alone is not this alarm: the
/// overshoot is counted inside `pinned_uncharged`, which subtracts only `min(size, arc_cap)`. A host without the ZFS module
/// has no ARC and no guard.
public sealed interface ArcGuard {
    /// The parameter and the current size, in bytes; neither is negative on any construction path (`ByteCounts`), which is what
    /// makes `parameter == 0` the whole of "no cap" in `uncapped`.
    record ArcReading(long parameter, long size) {
        public ArcReading(long parameter, long size) {
            this.parameter = parameter;
            this.size = size;
            ByteCounts.check(ArcReading.class, parameter, size).unwrap();
        }

        public static Result<ArcReading> arcReading(long parameter, long size) {
            return ByteCounts.check(ArcReading.class, parameter, size).map(_ -> new ArcReading(parameter, size));
        }
    }

    /// `none` when the parameter file is proven absent (no ZFS). A parameter that is there but unreadable (a directory above it
    /// that cannot be entered included) or not a number, an `arcstats` that is absent on a host whose parameter is there, cut
    /// short or without a `size` row, is a failure: a guard that cannot read its input must not read as quiet.
    static Result<Option<ArcReading>> read(HostFiles files) {
        return files.find(HostPath.ARC_MAX.path())
                    .flatMap(found -> found.fold(() -> success(Option.<ArcReading> none()),
                                                 parameter -> zfs(files, parameter)));
    }

    /// The alarm condition: no cap at all, or a cap above the term.
    static boolean uncapped(ArcReading reading, long arcCap) {
        return reading.parameter() == 0 || reading.parameter() > arcCap;
    }

    private static Result<Option<ArcReading>> zfs(HostFiles files, String parameter) {
        return Result.all(HostText.number(HostPath.ARC_MAX.path(),
                                          parameter),
                          files.read(HostPath.ARCSTATS.path()).flatMap(ArcGuard::sizeOf))
                     .flatMap(ArcReading::arcReading)
                     .map(reading -> some(reading));
    }

    /// The `size` row of `arcstats`: `size  <type>  <bytes>`; the two header lines above the rows are not rows.
    private static Result<Long> sizeOf(String text) {
        return HostText.complete("arcstats", text)
                       .flatMap(ArcGuard::sizeRow)
                       .flatMap(ArcGuard::sizeData);
    }

    private static Result<String> sizeRow(String text) {
        return Option.from(text.lines().map(String::trim).filter(ArcGuard::isSizeRow).findFirst()).toResult(HostError.Unreadable.unreadable("arcstats",
                                                                                                                                            "no size row, the read is cut short"));
    }

    private static boolean isSizeRow(String line) {
        return line.split("\\s+") [0]
                   .equals("size");
    }

    private static Result<Long> sizeData(String row) {
        var parts = row.split("\\s+");

        return parts.length == 3
               ? HostText.number("arcstats size", parts[2])
               : HostError.Malformed.malformed("arcstats", "size row is not name, type, data: " + row).result();
    }

    record unused() implements ArcGuard {}
}
