package org.pragmatica.temper.v2.agent.memory;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.Grammar;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;


/// `/proc/meminfo` read against `Grammar.MEMINFO`: `Key:   123 kB` is a byte figure, 123 * 1024, and `HugePages_Total:  0` is a
/// count. A key the grammar names has its one unit (a byte key without `kB`, or a count with it, makes the whole file
/// unreadable); a field the text lacks, or a text cut short, is `Unreadable`, never zero.
public record MemInfo(HostTable table) {
    public MemInfo(HostTable table) {
        this.table = table;
        Components.nonNull(this);
    }

    public static Result<MemInfo> memInfo(String text) {
        return HostText.table(Grammar.MEMINFO, text).map(MemInfo::new);
    }

    public static Result<MemInfo> memInfo(HostFiles files) {
        return HostText.read(files, HostPath.MEMINFO).map(MemInfo::new);
    }

    /// The named byte figure.
    public Result<Long> field(String key) {
        return table.bytes(key);
    }

    /// The named count: a key written without a unit.
    public Result<Long> count(String key) {
        return table.plain(key);
    }
}
