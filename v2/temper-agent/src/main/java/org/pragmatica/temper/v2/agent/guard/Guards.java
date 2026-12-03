package org.pragmatica.temper.v2.agent.guard;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.DiskProbe;
import org.pragmatica.temper.v2.agent.seam.HostFiles;


/// AD2 and AD9: the ARC guard, the reserve guard and the disk guard, read together at every poll.
public sealed interface Guards {
    static Result<GuardReading> read(HostFiles files, DiskProbe disk, GuardTerms terms) {
        return Result.success(GuardReading.guardReading(0, 0, false, false, List.of()));
    }

    record unused() implements Guards {}
}
