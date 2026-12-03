package org.pragmatica.temper.v2.agent.memory;

import java.util.Map;
import java.util.Map.Entry;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;


/// A cgroup `memory.stat`, as the kernel writes it: one `<key> <bytes>` pair per line. Fields are read by name; a field the
/// text lacks is a failure, never zero (D575: the formula's fields are named, never derived from `file`).
public record MemoryStat(Map<String, Long> fields) {
    private static final String WHAT = "memory.stat";

    public MemoryStat(Map<String, Long> fields) {
        fields = Map.copyOf(fields);
        this.fields = fields;
        Components.nonNull(this);
    }

    public static Result<MemoryStat> memoryStat(String text) {
        return HostText.table(WHAT, text, MemoryStat::pair).map(MemoryStat::new);
    }

    public Result<Long> field(String key) {
        return HostText.field(WHAT, fields, key);
    }

    private static Result<Entry<String, Long>> pair(String line) {
        var parts = line.trim().split("\\s+");

        return parts.length == 2
               ? HostText.number(WHAT, parts[1]).map(value -> Map.entry(parts[0], value))
               : HostError.Malformed.malformed(WHAT, "not a key and a value: " + line).result();
    }
}
