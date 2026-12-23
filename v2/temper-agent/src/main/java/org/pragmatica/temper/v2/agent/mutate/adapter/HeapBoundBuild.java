package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.mutate.Bound;
import org.pragmatica.temper.v2.agent.mutate.MutantBuild;
import org.pragmatica.temper.v2.protocol.check.Components;


/// Stub for the red run.
public record HeapBoundBuild(MutantBuild builds, Path log) implements MutantBuild {
    public HeapBoundBuild(MutantBuild builds, Path log) {
        this.builds = builds;
        this.log = log;
        Components.nonNull(this);
    }

    public static HeapBoundBuild heapBoundBuild(MutantBuild builds, Path log) {
        return new HeapBoundBuild(builds, log);
    }

    @Override
    public Result<BuildEnd> build(String mid, List<String> argv, Option<Bound> bound) {
        return builds.build(mid, argv, bound);
    }
}
