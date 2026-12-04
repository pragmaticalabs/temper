package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// STUB (red commit).
public record DiskTickets(org.pragmatica.temper.v2.agent.seam.HostDirectory directories,
                          org.pragmatica.temper.v2.agent.seam.HostFiles files,
                          String dir) implements TicketFiles {
    public static DiskTickets diskTickets(org.pragmatica.temper.v2.agent.seam.HostDirectory directories,
                                          org.pragmatica.temper.v2.agent.seam.HostFiles files,
                                          String dir) {
        return new DiskTickets(directories, files, dir);
    }

    @Override
    public Result<List<TicketId>> tickets() {
        return Causes.cause("stub").result();
    }

    @Override
    public Result<Option<String>> find(TicketId id, String file) {
        return Causes.cause("stub").result();
    }
}
