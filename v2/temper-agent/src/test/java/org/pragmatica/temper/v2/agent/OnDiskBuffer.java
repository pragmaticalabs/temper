package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.pragmatica.temper.v2.agent.adapter.DiskTickets;
import org.pragmatica.temper.v2.agent.adapter.DiskUploadBuffer;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.HostDirectories;
import org.pragmatica.temper.v2.agent.upload.UploadBuffer;

/// The production disk buffer over a temp dir, with the listing the agent builds for it (`DiskTickets` over the same root): the
/// tests' stand-in for the wiring `AgentMain` does, since the buffer has no entry that builds its own listing.
final class OnDiskBuffer {
    private OnDiskBuffer() {}

    static UploadBuffer over(Path tickets) {
        return DiskUploadBuffer.diskUploadBuffer(tickets,
                                                 DiskTickets.diskTickets(HostDirectories.rootedDirectories(tickets),
                                                                         HostAdapters.rootedFiles(tickets),
                                                                         "/"));
    }
}
