package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.DiskTickets;
import org.pragmatica.temper.v2.agent.adapter.GcTickets;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.HostDirectories;
import org.pragmatica.temper.v2.agent.gc.GcTicket;

/// The collector's reading of a temp dir of tickets over the agent's own listing (`DiskTickets`, as `AgentMain` builds it), with
/// nothing yet settled: the tests' stand-in for the wiring, since `GcTickets` has no entry that builds its own listing.
public final class OnDiskGcTickets {
    private OnDiskGcTickets() {}

    public static Result<List<GcTicket>> read(Path tickets) {
        return GcTickets.read(tickets,
                              DiskTickets.diskTickets(HostDirectories.rootedDirectories(tickets),
                                                      HostAdapters.rootedFiles(tickets),
                                                      "/"));
    }
}
