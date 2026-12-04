package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.seam.HostDirectory;
import org.pragmatica.temper.v2.agent.seam.HostError.Absent;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;


/// The production `TicketFiles`: `<dir>/<id>/<file>` on the host (`dir` is `tickets` under the state directory, D448, D1023). Both
/// reads are three-way: a tickets directory the host proves absent is an empty book (a host that has accepted nothing), one that
/// cannot be listed is a failure, and so is a directory whose name is not a ticket id.
public record DiskTickets(HostDirectory directories, HostFiles files, String dir) implements TicketFiles {
    public DiskTickets(HostDirectory directories, HostFiles files, String dir) {
        this.directories = directories;
        this.files = files;
        this.dir = dir;
        Components.nonNull(this);
    }

    public static DiskTickets diskTickets(HostDirectory directories, HostFiles files, String dir) {
        return new DiskTickets(directories, files, dir);
    }

    @Override
    public Result<List<TicketId>> tickets() {
        return directories.subdirectories(dir)
                          .fold(cause -> cause instanceof Absent
                                         ? success(List.<String> of())
                                         : cause.<List<String>> result(),
                                names -> success(names))
                          .flatMap(names -> Result.allOf(names.stream()
                                                              .map(TicketId::ticketId)
                                                              .toList()));
    }

    @Override
    public Result<Option<String>> find(TicketId id, String file) {
        return files.find(dir + "/" + id.value() + "/" + file);
    }
}
