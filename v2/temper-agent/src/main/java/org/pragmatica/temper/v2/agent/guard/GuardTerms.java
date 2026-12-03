package org.pragmatica.temper.v2.agent.guard;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.utils.Causes.cause;


/// The terms the three guards compare against (D705-727): `arc_cap`, `reserve`, `overlap` (`none` until C17 reads it, so the
/// upper bound is used; `some(0)` on a host with no ARC), `disk_floor` and the path whose filesystem is measured.
///
/// Every byte count is `>= 0`, on the way in: the factory refuses a negative one, naming the field. The reserve guard's clamps
/// rely on it (`overlap >= 0` makes the clamp on the uncharged reclaimable bytes redundant with the one on the subtraction).
public record GuardTerms(long arcCap, long reserve, Option<Long> overlap, long diskFloor, String workspace) {
    public GuardTerms(long arcCap, long reserve, Option<Long> overlap, long diskFloor, String workspace) {
        this.arcCap = arcCap;
        this.reserve = reserve;
        this.overlap = overlap;
        this.diskFloor = diskFloor;
        this.workspace = workspace;
        Components.nonNull(this);
    }

    public static Result<GuardTerms> guardTerms(long arcCap,
                                                long reserve,
                                                Option<Long> overlap,
                                                long diskFloor,
                                                String workspace) {
        return Result.all(bytes("arc_cap", arcCap),
                          bytes("reserve", reserve),
                          Verify.ensureOption(overlap,
                                              Verify.Is::nonNegative,
                                              negative("overlap")),
                          bytes("disk_floor", diskFloor))
                     .map((cap, kept, known, floor) -> new GuardTerms(cap, kept, known, floor, workspace));
    }

    private static Result<Long> bytes(String field, long value) {
        return Verify.ensure(value, Verify.Is::nonNegative, negative(field));
    }

    private static Cause negative(String field) {
        return cause("Guard term " + field + " is a byte count and cannot be negative");
    }
}
