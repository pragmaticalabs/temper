package org.pragmatica.temper.v2.agent.adapter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.TicketCreation;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// `<tickets dir>/<id>/<file>` created once: the unique sibling, synced, hard-linked into place, the directory synced
/// (`DiskRecordWriter.writeOnce`, the write of `record.json` and `unit.json`), so two creates of one file leave the first text and
/// refuse the second (`AlreadyRecorded`). The ticket directory itself is made first; its own entry in the tickets directory is not
/// synced: a directory lost in a crash is an offer the controller makes again.
public record DiskTicketCreation(Path ticketsDir) implements TicketCreation {
    public DiskTicketCreation(Path ticketsDir) {
        this.ticketsDir = ticketsDir;
        Components.nonNull(this);
    }

    public static TicketCreation diskTicketCreation(Path ticketsDir) {
        return new DiskTicketCreation(ticketsDir);
    }

    @Override
    public Result<Unit> create(TicketId id, String file, String text) {
        var ticket = ticketsDir.resolve(id.value());

        return Result.lift(thrown -> Causes.cause("The directory of ticket " + id.value()
                                                 + " could not be made: " + Causes.fromThrowable(thrown).message()),
                           (ThrowingFn0<Path>)() -> Files.createDirectories(ticket))
                     .flatMap(made -> DiskRecordWriter.writeOnce(ticket,
                                                                 file,
                                                                 text.getBytes(StandardCharsets.UTF_8),
                                                                 name -> UnitError.AlreadyRecorded.alreadyRecorded(name,
                                                                                                                   file),
                                                                 DiskRecordWriter.synced(DiskRecordWriter.channels()),
                                                                 DiskRecordWriter.published(DiskRecordWriter.channels(),
                                                                                            name -> UnitError.AlreadyRecorded.alreadyRecorded(name,
                                                                                                                                              file))));
    }
}
