package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.check.Components;


/// One build in its own sub-cgroup `m-<mid>/` (MU1): the control (`mid` `control`, no bound) or a mutant (the control's bound,
/// which the build is killed at). It answers what ONE build produced; the driver decides what that means.
public interface MutantBuild {
    Result<BuildEnd> build(String mid, List<String> argv, Option<Bound> bound);

    /// What a build left: its own run, whether it was killed at its memory limit, and the CPU and wall time it used.
    record BuildEnd(OwnRun run, boolean oom, long cpuUsec, long wallMillis) {
        public BuildEnd(OwnRun run, boolean oom, long cpuUsec, long wallMillis) {
            this.run = run;
            this.oom = oom;
            this.cpuUsec = cpuUsec;
            this.wallMillis = wallMillis;
            Components.nonNull(this);
        }

        public static BuildEnd buildEnd(OwnRun run, boolean oom, long cpuUsec, long wallMillis) {
            return new BuildEnd(run, oom, cpuUsec, wallMillis);
        }
    }
}
