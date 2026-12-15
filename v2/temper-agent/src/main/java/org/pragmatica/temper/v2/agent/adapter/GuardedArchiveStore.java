package org.pragmatica.temper.v2.agent.adapter;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Functions.ThrowingRunnable;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.unit.Archive;
import org.pragmatica.temper.v2.agent.unit.ArchiveStore;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The per-ticket boundary of the archive (C-378, #378 mechanism 2): an archive that fails is the ticket's own failure and never the agent's.
/// Every attempt is counted DURABLY BEFORE it is made, one byte appended to `tickets/<id>/archive-attempts` and forced to the disk (the count is the file's size, so
/// no number is parsed), because the restart of an agent that an attempt killed IS the loop: an in-memory count would start again at zero on every restart. The first
/// attempt that fails is the ticket's failure like any seal failure (its local alarm, the next poll tries again). The second that fails, and any attempt found already
/// counted twice by a restart, is `ArchiveAbandoned`: the seal then writes `LOST(archive-failed)` with an archive of no parts, and the archive is never attempted again.
/// An attempt is made under a `catch` of `Throwable` (`Result.lift` rethrows the fatal ones): an `Error` of the archive (a heap that ran out) is that ticket's failure and the agent goes on serving the
/// others. A successful assemble clears the count durably (`cleared`), so the count is of consecutive failed attempts only. Recovery: FER (degrade forward). The guarantee is that a ticket whose archive fails costs the host two attempts and then a sealed record without an archive, never a
/// loop and never a stopped agent; the mechanism is the durable attempt count. A JVM that dies WITHIN an attempt (an `Error` that is not delivered, a kill) leaves the count
/// begun, so the restart counts it as a failed attempt. MARKED GUESS: the count of two attempts (the ruling names "twice"), and the file in the ticket's directory rather than
/// its `out` directory (the unit owns `out`; the ticket's directory is the agent's own and already holds the parts the archive is built from). Pinned by `ArchiveFailingTwiceSealsLostTest`.
public sealed interface GuardedArchiveStore {
    String ATTEMPTS = "archive-attempts";
    /// The attempt at which a failure is final.
    long LAST_ATTEMPT = 2;

    static ArchiveStore guarded(ArchiveStore inner, Path tickets) {
        return new ArchiveStore() {
            @Override
            public Result<Archive> assemble(TicketId id) {
                var ticket = tickets.resolve(id.value());

                return counted(ticket).flatMap(attempt -> attempted(inner, id, attempt))
                                      .flatMap(archive -> cleared(ticket).map(_ -> archive));
            }

            @Override
            public Result<Archive> abandoned(TicketId id) {
                return inner.abandoned(id);
            }

            @Override
            public Result<Unit> keep(TicketId id, Archive archive) {
                return inner.keep(id, archive);
            }
        };
    }

    /// An attempt beyond the last is not made: it was begun twice already, so the ticket is abandoned at once.
    private static Result<Archive> attempted(ArchiveStore inner, TicketId id, long attempt) {
        return attempt > LAST_ATTEMPT
               ? UnitError.ArchiveAbandoned.archiveAbandoned(id.value(),
                                                             "begun " + (attempt - 1) + " times already")
                                           .result()
               : attempt(inner, id).fold(cause -> finalFailure(id, attempt, cause), archive -> Result.success(archive));
    }

    private static Result<Archive> finalFailure(TicketId id, long attempt, Cause cause) {
        return attempt >= LAST_ATTEMPT
               ? UnitError.ArchiveAbandoned.archiveAbandoned(id.value(),
                                                             cause.message())
                                           .result()
               : cause.result();
    }

    /// A successful assemble clears the count durably before the seal goes on: the count is of CONSECUTIVE failed attempts of the current archive, so an archive that was made and a seal
    /// that then failed (`keep`, the record write) must not leave a count that the next retry's attempt adds to. The file is deleted and the ticket's directory is forced to the disk
    /// (a directory `FileChannel` is forced, as `DiskRecordWriter` does). A failure to clear is the seal's failure, never ignored: the next poll assembles again.
    private static Result<Unit> cleared(Path ticket) {
        var file = ticket.resolve(ATTEMPTS);

        return Result.lift(unusable(file),
                           (ThrowingFn0<Boolean>)() -> Files.deleteIfExists(file))
                     .flatMap(_ -> Result.lift(unusable(file),
                                               (ThrowingRunnable)() -> synced(ticket)));
    }

    private static void synced(Path directory) throws IOException {
        try (var channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        }
    }

    /// The attempt's number, after it is counted: one byte appended and forced, then the file's size.
    private static Result<Long> counted(Path ticket) {
        var file = ticket.resolve(ATTEMPTS);

        return Result.lift(unusable(file),
                           (ThrowingFn0<Path>)() -> Files.createDirectories(ticket))
                     .flatMap(_ -> Result.lift(unusable(file),
                                               (ThrowingFn0<Path>)() -> Files.write(file,
                                                                                    new byte[]{1},
                                                                                    StandardOpenOption.CREATE,
                                                                                    StandardOpenOption.APPEND,
                                                                                    StandardOpenOption.SYNC)))
                     .flatMap(_ -> Result.lift(unusable(file),
                                               (ThrowingFn0<Long>)() -> Files.size(file)));
    }

    /// The one `catch` of `Throwable` of the archive's path, written by hand because `Result.lift` does not do it: it rethrows the fatal ones (`Causes.rethrowIfFatal`: an
    /// `OutOfMemoryError` is the very failure of #378), so a `lift` here would let the `Error` out to the agent's main thread, which is the JVM's exit. What the attempt held is garbage
    /// once its frames are gone, so the agent that catches the `Error` here has its heap back and goes on with the next ticket.
    private static Result<Archive> attempt(ArchiveStore inner, TicketId id) {
        try {
            return inner.assemble(id);
        } catch (Throwable thrown) {
            return Causes.fromThrowable(thrown).result();
        }
    }

    private static Fn1<Cause, Throwable> unusable(Path path) {
        return thrown -> UnitError.ArchiveNotBuilt.archiveNotBuilt(path.toString(),
                                                                   Causes.fromThrowable(thrown).message());
    }

    record unused() implements GuardedArchiveStore {}
}
