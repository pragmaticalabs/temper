package org.pragmatica.temper.v2.agent.window;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;


/// `/proc/vmstat`, read against its grammar: the one counter the window reads is the kernel's own `oom_kill`; a file without
/// it is a failure, never zero kills.
public sealed interface Vmstat {
    static Result<Long> oomKill(HostFiles files) {
        return HostText.read(files, HostPath.VMSTAT).flatMap(table -> table.plain("oom_kill"));
    }

    record unused() implements Vmstat {}
}
