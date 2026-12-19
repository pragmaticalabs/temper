package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;


/// The durable count of a per-ticket step's attempts (C-378 for the archive, C-T492 for the findings read): one byte appended to `<ticket>/<name>` and forced to the disk BEFORE the attempt
/// is made, the count being the file's size (no number is parsed), because the restart of an agent that an attempt killed IS the loop and an in-memory count would start again at zero on every
/// restart. An attempt that ends clears the count durably (the file deleted, the ticket's directory forced). A JVM that dies within an attempt leaves it begun, so the restart sees it.
public sealed interface DurableAttempts {
    /// The attempt's number, after it is counted: one byte appended and forced, then the file's size.
    static Result<Long> counted(Path ticket, String name, Fn1<Cause, Throwable> unusable) {
        var file = ticket.resolve(name);

        return Result.lift(unusable,
                           (ThrowingFn0<Path>)() -> Files.createDirectories(ticket))
                     .flatMap(_ -> Result.lift(unusable,
                                               (ThrowingFn0<Path>)() -> Files.write(file,
                                                                                    new byte[]{1},
                                                                                    StandardOpenOption.CREATE,
                                                                                    StandardOpenOption.APPEND,
                                                                                    StandardOpenOption.SYNC)))
                     .flatMap(_ -> Result.lift(unusable,
                                               (ThrowingFn0<Long>)() -> Files.size(file)));
    }

    /// The count deleted and the ticket's directory forced to the disk (the force is `DiskRecordWriter`'s own directory force).
    static Result<Unit> cleared(Path ticket, String name, Fn1<Cause, Throwable> unusable) {
        var file = ticket.resolve(name);

        return Result.lift(unusable,
                           (ThrowingFn0<Boolean>)() -> Files.deleteIfExists(file))
                     .flatMap(_ -> DiskRecordWriter.synced(DiskRecordWriter.channels()).sync(ticket));
    }

    record unused() implements DurableAttempts {}
}
