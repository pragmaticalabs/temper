package org.pragmatica.temper.v2.agent.drift;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.utils.Causes.cause;


/// The terms the drift read compares the host with (D675-679): the `memory.max` of the three slices (`Q`, `L`, `S`) and the
/// two `[drift]` values of the terms file. Every number is `>= 0` on the way in. The terms layer derives `Q`; this record only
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
    }

    public static Result<DriftTerms> driftTerms(long queueMax,
                                                long loginMax,
                                                long standingMax,
                                                long minFreeKbytes,
                                                long watermarkScaleFactor) {
        return Result.all(count("Q", queueMax),
                          count("L", loginMax),
                          count("S", standingMax),
                          count("min_free_kbytes", minFreeKbytes),
                          count("watermark_scale_factor", watermarkScaleFactor)).map(DriftTerms::new);
    }

    private static Result<Long> count(String field, long value) {
        return Verify.ensure(value, Verify.Is::nonNegative, cause("Drift term " + field + " cannot be negative"));
    }
}
