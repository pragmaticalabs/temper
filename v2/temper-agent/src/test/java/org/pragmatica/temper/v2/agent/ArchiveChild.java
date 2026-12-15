package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.pragmatica.temper.v2.agent.adapter.ArchiveParts;
import org.pragmatica.temper.v2.agent.adapter.DiskArchiveStore;
import org.pragmatica.temper.v2.protocol.record.TicketId;

/// The archive run in a JVM of its own, under the heap the test gives it (`-Xmx`): `parts <tickets> <ws> <out> <id>` writes `reports.xml` and `log-tail.txt`; `assemble` goes on to the archive and keeps `archive.tar`.
/// Exit 0 when the archive was made, 3 when it failed (the cause on stderr); an `OutOfMemoryError` is the JVM's own exit.
public final class ArchiveChild {
    private ArchiveChild() {}

    public static void main(String[] args) {
        var tickets = Path.of(args[1]);
        var workspaces = Path.of(args[2]);
        var out = Path.of(args[3]);
        var id = TicketId.fromWire(args[4]);
        var result = args[0].equals("parts")
                     ? ArchiveParts.written(tickets.resolve(id.value()), workspaces.resolve(id.value()), out.resolve(id.value()))
                     : assembled(tickets, workspaces, out, id);

        result.onFailure(cause -> System.err.println("ARCHIVE FAILED: " + cause.message()));
        System.exit(result.isSuccess() ? 0 : 3);
    }

    private static org.pragmatica.lang.Result<org.pragmatica.lang.Unit> assembled(Path tickets, Path workspaces, Path out, TicketId id) {
        var store = DiskArchiveStore.diskArchiveStore(tickets, workspaces, out);

        return store.assemble(id).flatMap(archive -> store.keep(id, archive));
    }
}
