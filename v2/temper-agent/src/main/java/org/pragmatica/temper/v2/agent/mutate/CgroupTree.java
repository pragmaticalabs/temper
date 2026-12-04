package org.pragmatica.temper.v2.agent.mutate;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;


public record CgroupTree(CgroupFs fs, long budget, long driverNeed) {
    public static Result<CgroupTree> cgroupTree(CgroupFs fs, long budget, long driverNeed) {
        return Causes.cause("stub").result();
    }

    public Result<Unit> joinDriver(long pid) {
        return Result.unitResult();
    }

    public Result<Unit> open(String mid) {
        return Result.unitResult();
    }

    public Result<Unit> admit(String mid, long pid) {
        return Result.unitResult();
    }

    public Result<Unit> kill(String mid) {
        return Result.unitResult();
    }

    public Result<Long> cpuUsec(String mid) {
        return Causes.cause("stub").result();
    }

    public Result<Boolean> oomed(String mid) {
        return Causes.cause("stub").result();
    }
}
