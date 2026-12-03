package org.pragmatica.temper.v2.agent.memory;

import java.util.Map;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.protocol.check.Components;


/// A cgroup `memory.stat`, as the kernel writes it: one `<key> <bytes>` pair per line.
public record MemoryStat(Map<String, Long> fields) {
    public MemoryStat(Map<String, Long> fields) {
        fields = Map.copyOf(fields);
        this.fields = fields;
        Components.nonNull(this);
    }

    public static Result<MemoryStat> memoryStat(String text) {
        return HostError.Malformed.malformed("memory.stat", "not read yet").result();
    }

    public Result<Long> field(String key) {
        return HostError.Malformed.malformed("memory.stat", "not read yet").result();
    }
}
