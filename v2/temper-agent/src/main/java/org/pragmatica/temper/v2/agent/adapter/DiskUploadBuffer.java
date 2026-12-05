package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.Path;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.upload.UploadBuffer;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The record path's write side of `~/.temper/tickets/<id>/`: the `uploaded` mark is an empty file (MARKED GUESS, `UploadPaths`),
/// a removal is of one named file and repeatable. A mark that cannot be read is a failure, never `false` (C-S2-HOSTREAD): `false`
/// is only what a file proven absent says (the three-way read of `HostFiles`; a probe such as `Files.exists` answers `false` for a
/// path it cannot see). No failure text carries a file's content.
public sealed interface DiskUploadBuffer {
    static UploadBuffer diskUploadBuffer(Path tickets) {
        return new UploadBuffer() {
            @Override
            public Result<Unit> markUploaded(TicketId id) {
                return Result.lift(unusable(),
                                   (ThrowingFn0<Path>)() -> Files.write(file(tickets, id, UploadPaths.UPLOADED),
                                                                        new byte[0]))
                             .mapToUnit();
            }

            @Override
            public Result<Boolean> uploaded(TicketId id) {
                return HostAdapters.rootedFiles(tickets)
                                   .find("/" + id.value() + "/" + UploadPaths.UPLOADED)
                                   .map(Option::isPresent);
            }

            @Override
            public Result<Unit> remove(TicketId id, String file) {
                return Result.lift(unusable(),
                                   (ThrowingFn0<Boolean>)() -> Files.deleteIfExists(file(tickets, id, file)))
                             .mapToUnit();
            }
        };
    }

    private static Path file(Path tickets, TicketId id, String name) {
        return tickets.resolve(id.value())
                      .resolve(name);
    }

    private static Fn1<Cause, Throwable> unusable() {
        return thrown -> Causes.cause("The upload buffer of the ticket directory is not usable: " + thrown.getClass()
                                                                                                          .getSimpleName());
    }

    record unused() implements DiskUploadBuffer {}
}
