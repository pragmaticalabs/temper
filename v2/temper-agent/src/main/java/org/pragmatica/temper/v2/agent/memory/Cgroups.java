package org.pragmatica.temper.v2.agent.memory;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;


/// The cgroup v2 tree as the agent reads it.
public record Cgroups(HostFiles files) {
    public Cgroups(HostFiles files) {
        this.files = files;
        Components.nonNull(this);
    }

    public static Cgroups cgroups(HostFiles files) {
        return new Cgroups(files);
    }

    public Result<Long> pinned(String cgroup) {
        return Result.success(0L);
    }

    public Result<Long> memoryMax(String cgroup) {
        return HostError.Malformed.malformed("memory.max", "not read yet").result();
    }

    public Result<Long> residue(String queue, String agent, List<String> jobs) {
        return Result.success(0L);
    }

    public Result<Partitions> partitions() {
        return Result.success(Partitions.partitions(0, 0, 0));
    }
}
