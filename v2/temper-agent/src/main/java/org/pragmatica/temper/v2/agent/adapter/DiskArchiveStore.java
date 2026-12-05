package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.unit.Archive;
import org.pragmatica.temper.v2.agent.unit.ArchiveStore;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Unit.unit;


/// STUB (red commit): reads and keeps nothing yet.
public sealed interface DiskArchiveStore {
    static ArchiveStore diskArchiveStore(Path tickets) {
        return new ArchiveStore() {
            @Override
            public Result<Archive> assemble(TicketId id) {
                return ArchiveTars.archive(new byte[0], new byte[0]);
            }

            @Override
            public Result<Unit> keep(TicketId id, Archive archive) {
                return Result.success(unit());
            }
        };
    }

    record unused() implements DiskArchiveStore {}
}
