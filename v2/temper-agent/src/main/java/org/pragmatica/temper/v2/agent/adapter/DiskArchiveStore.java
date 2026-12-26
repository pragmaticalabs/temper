package org.pragmatica.temper.v2.agent.adapter;

import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.unit.Archive;
import org.pragmatica.temper.v2.agent.unit.ArchiveStore;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;


/// The archive on the ticket's directory (`tickets/<id>/`). It reads `log-tail.txt` and `reports.xml` (S4's seal writes them), and a
/// part proven absent reads as empty (MARKED GUESS: the reports being absent is the findings source's refusal to make, not the
/// archive's; a run with no log still has an archive). A part that cannot be read is a failure, never empty: the same three-way read
/// as the record's (`HostFiles.present`). `keep` writes `archive.tar` to a sibling with the bytes on the disk (`SYNC`), then renames it
/// onto the name; the record's own fsynced rename, which comes after and syncs the same directory, makes the rename durable.
public sealed interface DiskArchiveStore {
    String SIBLING = UploadPaths.ARCHIVE + ".tmp";

    /// The production archive: at the seal, `ArchiveParts` writes `log-tail.txt` and `reports.xml` from what the unit left in `out` and the workspace in `workspaces`
    /// (each under the ticket's id), then they are read as the parts of the archive.
    static ArchiveStore diskArchiveStore(Path tickets, Path workspaces, Path out) {
        return new ArchiveStore() {
            @Override
            public Result<Archive> assemble(TicketId id) {
                var ticket = tickets.resolve(id.value());

                return ArchiveParts.written(ticket,
                                            workspaces.resolve(id.value()),
                                            out.resolve(id.value()))
                                   .flatMap(leftOut -> logOf(ticket).flatMap(tail -> assembled(ticket, tail, leftOut)));
            }

            /// The archive of a ticket whose archive failed twice: the tar of an empty log and empty reports (no cut: nothing was read).
            @Override
            public Result<Archive> abandoned(TicketId id) {
                return ArchiveTars.archive(new byte[0], 0, new byte[0]);
            }

            @Override
            public Result<Unit> keep(TicketId id, Archive archive) {
                return kept(tickets.resolve(id.value()),
                            archive.tar());
            }
        };
    }

    private static Result<Archive> assembled(Path ticket, LogTail tail, long leftOut) {
        return reportsOf(ticket,
                         ArchiveTars.reportsRoomAfter(tail.last())).flatMap(reports -> ArchiveTars.archive(tail.last(),
                                                                                                           tail.length(),
                                                                                                           reports.first(),
                                                                                                           reports.length() + leftOut));
    }

    /// The last bytes of the log on the disk (at most the archive's bound) and the log's whole length; a log proven absent is empty.
    private static Result<LogTail> logOf(Path ticket) {
        var file = ticket.resolve(UploadPaths.LOG_TAIL);

        return HostAdapters.rootedFiles(ticket)
                           .present("/" + UploadPaths.LOG_TAIL)
                           .flatMap(there -> there
                                             ? tailOf(file)
                                             : success(new LogTail(new byte[0], 0)));
    }

    static Result<LogTail> tailOf(Path file) {
        return HostAdapters.readChannel(file, unusable(file), LinkOption.NOFOLLOW_LINKS).flatMap(opened -> tailOf(file,
                                                                                                                  opened));
    }

    private static Result<LogTail> tailOf(Path file, FileChannel opened) {
        return Result.lift(unusable(file),
                           (ThrowingFn0<LogTail>)() -> {
                               try (var channel = opened) {
                                   var size = channel.size();
                                   var buffer = ByteBuffer.allocate((int) Math.min(size, ArchiveTars.LOG_LIMIT));

                                   channel.position(size - buffer.capacity());
                                   while (buffer.hasRemaining() && channel.read(buffer) >= 0) {
                                       continue;
                                   }

                                   return new LogTail(buffer.array(), size);
                               }
                           });
    }

    record LogTail(byte[] last, long length) {}

    /// The first `room` bytes of the reports part and its whole length (a part proven absent is empty): the part is never read whole, it can be larger than the agent's heap (C-378).
    private static Result<HostAdapters.Head> reportsOf(Path ticket, int room) {
        return HostAdapters.rootedFiles(ticket)
                           .present("/" + UploadPaths.REPORTS)
                           .flatMap(there -> there
                                             ? HostAdapters.headOf(ticket.resolve(UploadPaths.REPORTS),
                                                                   room,
                                                                   unusable(ticket.resolve(UploadPaths.REPORTS)))
                                             : success(HostAdapters.Head.head(new byte[0], 0)));
    }

    private static Result<Unit> kept(Path ticket, byte[] tar) {
        return Result.lift(unusable(ticket),
                           (ThrowingFn0<Path>)() -> Files.createDirectories(ticket))
                     .flatMap(dir -> staged(dir.resolve(SIBLING),
                                            tar))
                     .flatMap(sibling -> renamed(sibling,
                                                 ticket.resolve(UploadPaths.ARCHIVE)));
    }

    private static Result<Path> staged(Path sibling, byte[] tar) {
        return Result.lift(unusable(sibling),
                           (ThrowingFn0<Path>)() -> Files.write(sibling,
                                                                tar,
                                                                StandardOpenOption.CREATE,
                                                                StandardOpenOption.TRUNCATE_EXISTING,
                                                                StandardOpenOption.WRITE,
                                                                StandardOpenOption.SYNC));
    }

    private static Result<Unit> renamed(Path sibling, Path archive) {
        return Result.lift(unusable(archive),
                           (ThrowingFn0<Path>)() -> Files.move(sibling, archive, StandardCopyOption.ATOMIC_MOVE))
                     .mapToUnit();
    }

    private static Fn1<Cause, Throwable> unusable(Path path) {
        return thrown -> UnitError.ArchiveNotBuilt.archiveNotBuilt(path.toString(),
                                                                   Causes.fromThrowable(thrown).message());
    }

    record unused() implements DiskArchiveStore {}
}
