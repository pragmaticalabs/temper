package org.pragmatica.temper.v2.agent.guard;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The terms the three guards compare against (D705-727): `arc_cap`, `reserve`, `overlap` (`none` until C17 reads it, so the
/// upper bound is used; `some(0)` on a host with no ARC), `disk_floor` and the path whose filesystem is measured.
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
        return Result.success(new GuardTerms(arcCap, reserve, overlap, diskFloor, workspace));
    }
}
