package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.upload.UploadBuffer;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The record path's write side of `~/.temper/tickets/<id>/`: the `uploaded` mark is an empty file (MARKED GUESS, `UploadPaths`),
/// a removal is of one named file and repeatable, and `cleaning` lists the tickets a stop left half cleaned (`UploadBuffer`). A mark that cannot be read is a failure, never `false` (C-S2-HOSTREAD): `false`
/// is only what a file proven absent says (the three-way read of `HostFiles`; a file-existence probe answers `false` for a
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
            public Result<List<TicketId>> cleaning() {
                return directories(tickets).flatMap(names -> Result.allOf(names.stream()
                                                                               .map(TicketId::ticketId)
                                                                               .toList()))
                                  .flatMap(ids -> Result.allOf(ids.stream().map(id -> cleaningOf(tickets, id)).toList()))
                                  .map(found -> found.stream()
                                                     .flatMap(Option::stream)
                                                     .toList());
            }

            @Override
            public Result<Unit> remove(TicketId id, String file) {
                return Result.lift(unusable(),
                                   (ThrowingFn0<Boolean>)() -> Files.deleteIfExists(file(tickets, id, file)))
                             .mapToUnit();
            }
        };
    }

    /// The ticket directories' names; a tickets directory proven absent has none, one that cannot be listed is a failure.
    private static Result<List<String>> directories(Path tickets) {
        return HostDirectories.rootedDirectories(tickets)
                              .subdirectories("/")
                              .fold(cause -> cause instanceof HostError.Absent
                                             ? Result.success(List.<String> of())
                                             : cause.<List<String>> result(),
                                    names -> Result.success(names));
    }

    private static Result<Option<TicketId>> cleaningOf(Path tickets, TicketId id) {
        var files = HostAdapters.rootedFiles(tickets);

        return files.present("/" + id.value() + "/" + UploadPaths.UPLOADED)
                    .flatMap(stored -> stored
                                       ? files.present("/" + id.value() + "/" + UploadPaths.ARCHIVE)
                                              .map(archived -> archived
                                                               ? Option.<TicketId> none()
                                                               : Option.some(id))
                                       : Result.success(Option.<TicketId> none()));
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
