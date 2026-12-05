package org.pragmatica.temper.v2.agent.mutate;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// MU7 (D1302-1304): the per-mutant bound is CPU, not wall time. A mutant is `TIMEOUT` (detected) when its sub-cgroup's CPU
/// exceeds 3x the control's and is at least 10 s; a wall time past 10x the control's ends a mutant that is starved rather than
/// looping: `TIMEOUT_WALL`, which carries no verdict. CPU is judged first, so a loop that is also slow is a detection.
public record Bound(long controlCpuUsec, long controlWallMillis) {
    public enum Reading {
        WITHIN,
        TIMEOUT,
        TIMEOUT_WALL
    }

    private static final long CPU_FACTOR = 3;
    private static final long WALL_FACTOR = 10;
    private static final long MIN_CPU_USEC = 10_000_000L;

    private static final Fn1<Cause, String> UNBOUNDED = Causes.forOneValue("The control measured %s: no bound can follow from it");

    public Bound(long controlCpuUsec, long controlWallMillis) {
        this.controlCpuUsec = controlCpuUsec;
        this.controlWallMillis = controlWallMillis;
        Components.nonNull(this);
    }

    /// The bound of a control that used `controlCpuUsec` of CPU over `controlWallMillis` of wall time; a control with no wall
    /// time or a negative reading measured nothing.
    public static Result<Bound> bound(long controlCpuUsec, long controlWallMillis) {
        return Verify.ensure(controlCpuUsec,
                             cpu -> cpu >= 0,
                             cpu -> UNBOUNDED.apply("cpu=" + cpu))
                     .flatMap(_ -> Verify.ensure(controlWallMillis,
                                                 wall -> wall > 0,
                                                 wall -> UNBOUNDED.apply("wall=" + wall)))
                     .map(_ -> new Bound(controlCpuUsec, controlWallMillis));
    }

    public Reading read(long cpuUsec, long wallMillis) {
        if (exceeds(cpuUsec, controlCpuUsec, CPU_FACTOR) && cpuUsec >= MIN_CPU_USEC) {
            return Reading.TIMEOUT;
        }

        return exceeds(wallMillis, controlWallMillis, WALL_FACTOR)
               ? Reading.TIMEOUT_WALL
               : Reading.WITHIN;
    }

    /// `value > control * factor` without overflow: a control too large to multiply cannot be exceeded by a long.
    private static boolean exceeds(long value, long control, long factor) {
        return control <= Long.MAX_VALUE / factor && value > control * factor;
    }
}
