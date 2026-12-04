package org.pragmatica.temper.v2.agent.mutate;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;


public record Bound(long controlCpuUsec, long controlWallMillis) {
    public enum Reading {
        WITHIN,
        TIMEOUT,
        TIMEOUT_WALL
    }

    public static Result<Bound> bound(long controlCpuUsec, long controlWallMillis) {
        return Causes.cause("stub").result();
    }

    public Reading read(long cpuUsec, long wallMillis) {
        return Reading.WITHIN;
    }
}
