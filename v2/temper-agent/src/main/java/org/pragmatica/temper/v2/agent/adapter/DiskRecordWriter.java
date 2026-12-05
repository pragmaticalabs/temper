package org.pragmatica.temper.v2.agent.adapter;

import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Functions.ThrowingRunnable;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.RecordBytes;
import org.pragmatica.temper.v2.agent.book.RecordWriter;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Unit.unit;


/// `tickets/<id>/record.json`, written once (IB4, design 1155): the bytes go to a sibling, the sibling is synced to the disk, then
/// it is renamed onto `record.json`, and the directory is synced so the rename itself is on the disk before the unit is stopped.
/// A failure at any step leaves no `record.json` (a sibling may remain; it is never read as a record). An existing `record.json` is
/// never replaced: it is read first by the three-way seam (an unreadable one refuses too), so the agent never re-seals.
public sealed interface DiskRecordWriter {
    String SIBLING = BookPaths.SEALED + ".tmp";

    /// Makes the file durable: its bytes are on the disk when this returns.
    interface Sync {
        Result<Unit> sync(Path file);
    }

    /// Puts the synced sibling on the record's name, and the rename on the disk.
    interface Publish {
        Result<Unit> publish(Path from, Path to);
    }

    static RecordWriter diskRecordWriter(Path tickets) {
        return diskRecordWriter(tickets, DiskRecordWriter::force, DiskRecordWriter::rename);
    }

    /// A file the writer makes durable, as a seam: a test fails or watches the force and the close.
    interface Channel {
        Result<Unit> force();
        Result<Unit> close();
    }

    /// STUB (red commit): the opener is ignored.
    interface Opener {
        Result<Channel> open(Path file);
    }

    static RecordWriter diskRecordWriter(Path tickets, Opener opener) {
        return diskRecordWriter(tickets);
    }

    /// The same writer with its two durable steps given, so a test orders them and fails them.
    static RecordWriter diskRecordWriter(Path tickets, Sync sync, Publish publish) {
        return (id, bytes) -> write(tickets.resolve(id.value()),
                                    id,
                                    bytes,
                                    sync,
                                    publish);
    }

    private static Result<Unit> write(Path ticket, TicketId id, RecordBytes bytes, Sync sync, Publish publish) {
        return refuseExisting(ticket, id).flatMap(free -> stage(ticket.resolve(SIBLING),
                                                                bytes))
                             .flatMap(sibling -> durable(sibling,
                                                         ticket.resolve(BookPaths.SEALED),
                                                         sync,
                                                         publish));
    }

    private static Result<Unit> refuseExisting(Path ticket, TicketId id) {
        return HostAdapters.rootedFiles(ticket)
                           .find("/" + BookPaths.SEALED)
                           .flatMap(found -> found.isPresent()
                                             ? UnitError.AlreadySealed.alreadySealed(id.value()).result()
                                             : Result.success(unit()));
    }

    private static Result<Path> stage(Path sibling, RecordBytes bytes) {
        return Result.lift(unwritten(sibling),
                           (ThrowingFn0<Path>)() -> Files.write(sibling, bytes.bytes()));
    }

    private static Result<Unit> durable(Path sibling, Path record, Sync sync, Publish publish) {
        return sync.sync(sibling)
                   .flatMap(synced -> publish.publish(sibling, record));
    }

    private static Result<Unit> force(Path file) {
        return Result.lift(unwritten(file),
                           (ThrowingFn0<FileChannel>)() -> FileChannel.open(file, StandardOpenOption.READ))
                     .flatMap(channel -> forcedAndClosed(channel, file));
    }

    /// The force and the close both run, in that order, whether or not the force failed: the channel is never left open.
    private static Result<Unit> forcedAndClosed(FileChannel channel, Path file) {
        return Result.all(Result.lift(unwritten(file),
                                      (ThrowingRunnable)() -> channel.force(true)),
                          Result.lift(unwritten(file),
                                      (ThrowingRunnable) channel::close))
                     .map((forced, closed) -> unit());
    }

    private static Result<Unit> rename(Path from, Path to) {
        return Result.lift(unwritten(to),
                           (ThrowingFn0<Path>)() -> Files.move(from, to, StandardCopyOption.ATOMIC_MOVE))
                     .flatMap(moved -> force(moved.getParent()));
    }

    private static Fn1<Cause, Throwable> unwritten(Path file) {
        return thrown -> UnitError.RecordNotWritten.recordNotWritten(file.toString(),
                                                                     Causes.fromThrowable(thrown).message());
    }

    record unused() implements DiskRecordWriter {}
}
