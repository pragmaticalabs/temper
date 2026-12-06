package org.pragmatica.temper.v2.agent.guard;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.ByteCounts;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The terms the three guards compare against (D705-727): `arc_cap`, `reserve`, `overlap` (`none` until C17 reads it, so the
/// upper bound is used; `some(0)` on a host with no ARC), `disk_floor`, the path whose filesystem is measured (`workspace`) and
/// the other paths the agent or a job writes to (`extraRoots`: the agent state dir, the rootless `temper-docker` data root). The
/// disk guard reads every one of them, so a full filesystem anywhere refuses (C-AD9-FS).
///
/// Every byte count is `>= 0`, on every construction path: the canonical constructor holds the one check, `ByteCounts`, derived
/// from the components, and the factory lifts it into a `Cause` that names the component. The reserve guard's clamp on the
/// subtraction relies on it (`overlap >= 0` makes a clamp on the reclaimable bytes below it redundant).
public record GuardTerms(long arcCap,
                         long reserve,
                         Option<Long> overlap,
                         long diskFloor,
                         String workspace,
                         List<String> extraRoots) {
    public GuardTerms(long arcCap,
                      long reserve,
                      Option<Long> overlap,
                      long diskFloor,
                      String workspace,
                      List<String> extraRoots) {
        extraRoots = List.copyOf(extraRoots);
        this.arcCap = arcCap;
        this.reserve = reserve;
        this.overlap = overlap;
        this.diskFloor = diskFloor;
        this.workspace = workspace;
        this.extraRoots = extraRoots;
        Components.nonNull(this);
        ByteCounts.check(GuardTerms.class, arcCap, reserve, overlap, diskFloor, workspace, extraRoots).unwrap();
    }

    public static Result<GuardTerms> guardTerms(long arcCap,
                                                long reserve,
                                                Option<Long> overlap,
                                                long diskFloor,
                                                String workspace,
                                                List<String> extraRoots) {
        return ByteCounts.check(GuardTerms.class, arcCap, reserve, overlap, diskFloor, workspace, extraRoots).map(_ -> new GuardTerms(arcCap,
                                                                                                                                      reserve,
                                                                                                                                      overlap,
                                                                                                                                      diskFloor,
                                                                                                                                      workspace,
                                                                                                                                      extraRoots));
    }
}
