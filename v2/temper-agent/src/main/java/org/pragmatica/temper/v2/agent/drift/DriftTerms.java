package org.pragmatica.temper.v2.agent.drift;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.ByteCounts;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The terms the drift read compares the host with (D675-679): the `memory.max` of the three slices (`Q`, `L`, `S`) and the
/// two `[drift]` values of the terms file. Every number is `>= 0` on every construction path: the canonical constructor holds the one check (`ByteCounts`, derived from the
/// components) and the factory lifts it into a `Cause` that names the component. The terms layer derives `Q`; this record only
/// carries it.
public record DriftTerms(long queueMax,
                         long loginMax,
                         long standingMax,
                         long minFreeKbytes,
                         long watermarkScaleFactor) {
    public DriftTerms(long queueMax, long loginMax, long standingMax, long minFreeKbytes, long watermarkScaleFactor) {
        this.queueMax = queueMax;
        this.loginMax = loginMax;
        this.standingMax = standingMax;
        this.minFreeKbytes = minFreeKbytes;
        this.watermarkScaleFactor = watermarkScaleFactor;
        Components.nonNull(this);
        ByteCounts.check(DriftTerms.class, queueMax, loginMax, standingMax, minFreeKbytes, watermarkScaleFactor).unwrap();
    }

    public static Result<DriftTerms> driftTerms(long queueMax,
                                                long loginMax,
                                                long standingMax,
                                                long minFreeKbytes,
                                                long watermarkScaleFactor) {
        return ByteCounts.check(DriftTerms.class, queueMax, loginMax, standingMax, minFreeKbytes, watermarkScaleFactor).map(_ -> new DriftTerms(queueMax,
                                                                                                                                                loginMax,
                                                                                                                                                standingMax,
                                                                                                                                                minFreeKbytes,
                                                                                                                                                watermarkScaleFactor));
    }
}
