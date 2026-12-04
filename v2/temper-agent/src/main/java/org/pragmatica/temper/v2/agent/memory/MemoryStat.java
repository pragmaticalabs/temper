package org.pragmatica.temper.v2.agent.memory;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;


/// A cgroup `memory.stat`, as the kernel writes it: one `<key> <bytes>` pair per line, read against the grammar of its table
/// entry (the root cgroup's and a job's name different required keys). Fields are read by name; a field the text lacks is a
/// failure, never zero (D575: the formula's fields are named, never derived from `file`).
public record MemoryStat(HostTable table) {
    public MemoryStat(HostTable table) {
        this.table = table;
        Components.nonNull(this);
    }

    /// The text of the given entry (`ROOT_MEMORY_STAT` or `CGROUP_MEMORY_STAT`).
    public static Result<MemoryStat> memoryStat(HostPath file, String text) {
        return HostText.table(file.grammar(),
                              text)
                       .map(MemoryStat::new);
    }

    /// The root cgroup's `memory.stat`.
    public static Result<MemoryStat> memoryStat(HostFiles files) {
        return HostText.read(files, HostPath.ROOT_MEMORY_STAT).map(MemoryStat::new);
    }

    /// The `memory.stat` of the named cgroup.
    public static Result<MemoryStat> memoryStat(HostFiles files, String cgroup) {
        return HostText.read(files, HostPath.CGROUP_MEMORY_STAT, cgroup).map(MemoryStat::new);
    }

    public Result<Long> field(String key) {
        return table.plain(key);
    }
}
