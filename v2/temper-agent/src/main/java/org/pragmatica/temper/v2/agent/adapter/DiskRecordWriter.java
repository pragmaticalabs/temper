package org.pragmatica.temper.v2.agent.adapter;

import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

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


/// `tickets/<id>/record.json`, written once (IB4, design 1155): the bytes go to a sibling of a name no other writer uses, the
/// sibling is synced to the disk, then it is HARD-LINKED onto `record.json` and unlinked, and the directory is synced so the link
/// itself is on the disk before the unit is stopped. Only then is `record.durable` created (C-V211E): the record is reported sealed
/// on the strength of that marker, never of `record.json` existing.
///
/// Write-once is the file system's, at the final step: `link(2)` fails when the name exists, so of two writers that both passed
/// the early read of `record.json` exactly one publishes and the other is refused (`AlreadySealed`) with the first record's bytes
/// intact; a `rename(2)` would have replaced them. The early read (an unreadable existing record refuses too) only spares the
/// work. A failure before the link leaves no `record.json` (the sibling may remain on a failed sync; it is never read as a record).
/// A failure AFTER the link (the unlink of the sibling, the directory sync) reports failure and leaves `record.json` in place, with
/// no marker: the record is published but not proven durable, so it is not sealed. `confirm` is the way out: it forces the file and
/// the directory again, marks, and never writes a second record; a `write` over it is refused (`AlreadySealed`).
public sealed interface DiskRecordWriter {
    /// Makes the file durable: its bytes are on the disk when this returns.
    interface Sync {
        Result<Unit> sync(Path file);
    }

    /// Puts the synced sibling on the record's name, once, and the new name on the disk.
    interface Publish {
        Result<Unit> publish(Path from, Path to);
    }

    /// A file the writer makes durable, as a seam: a test fails or watches the force and the close.
    interface Channel {
        Result<Unit> force();
        Result<Unit> close();
    }

    /// Opens a file (or a directory) for the force; production opens a `FileChannel`, a test supplies a fault-injecting one.
    interface Opener {
        Result<Channel> open(Path file);
    }

    static RecordWriter diskRecordWriter(Path tickets) {
        return diskRecordWriter(tickets, channels());
    }

    /// The production opener: a `FileChannel` over the file or directory.
    static Opener channels() {
        return DiskRecordWriter::open;
    }

    /// The same writer over the channels the opener gives, so a test sees every force and close and fails one.
    static RecordWriter diskRecordWriter(Path tickets, Opener opener) {
        return diskRecordWriter(tickets, synced(opener), published(opener, UnitError.AlreadySealed::alreadySealed));
    }

    /// The same writer with its two durable steps given, so a test orders them and fails them.
    static RecordWriter diskRecordWriter(Path tickets, Sync sync, Publish publish) {
        return new Disk(tickets, sync, publish);
    }

    /// The durable steps over an opener: the force of a file.
    static Sync synced(Opener opener) {
        return file -> forced(file, opener);
    }

    /// The publish over an opener: link once, unlink the sibling, sync the directory; `exists` names a refusal by ticket id.
    static Publish published(Opener opener, Fn1<Cause, String> exists) {
        return (from, to) -> linked(from, to, exists).flatMap(done -> forced(to.getParent(), opener));
    }

    /// One file of a ticket directory, written once: the shared body of `record.json` and `unit.json`.
    static Result<Unit> writeOnce(Path ticket,
                                  String name,
                                  byte[] bytes,
                                  Fn1<Cause, String> exists,
                                  Sync sync,
                                  Publish publish) {
        return refuseExisting(ticket, name, exists).flatMap(free -> stage(ticket.resolve(name
                                                                                        + "." + UUID.randomUUID()
                                                                                        + ".tmp"),
                                                                          bytes))
                             .flatMap(sibling -> sync.sync(sibling)
                                                     .flatMap(synced -> publish.publish(sibling,
                                                                                        ticket.resolve(name))));
    }

    /// The durable marker, created after the file force and the directory sync. It is not synced: its loss is safe (the next seal
    /// confirms again) and its presence follows the directory sync.
    private static Result<Unit> marked(Path ticket) {
        var marker = ticket.resolve(BookPaths.DURABLE);

        return Result.lift(unwritten(marker),
                           (ThrowingFn0<Path>)() -> Files.write(marker, new byte[0]))
                     .map(done -> unit());
    }

    private static Result<byte[]> recordBytes(Path record) {
        return Result.lift(unwritten(record), (ThrowingFn0<byte[]>)() -> Files.readAllBytes(record));
    }

    private static Result<String> confirmed(Path ticket, Sync sync, byte[] body) {
        return sync.sync(ticket.resolve(BookPaths.SEALED))
                   .flatMap(file -> sync.sync(ticket))
                   .flatMap(directory -> marked(ticket))
                   .flatMap(marker -> RecordDigest.sha256(body));
    }

    private static Result<Unit> refuseExisting(Path ticket, String name, Fn1<Cause, String> exists) {
        return HostAdapters.rootedFiles(ticket)
                           .find("/" + name)
                           .flatMap(found -> found.isPresent()
                                             ? exists.apply(ticket.getFileName().toString())
                                                     .result()
                                             : Result.success(unit()));
    }

    private static Result<Path> stage(Path sibling, byte[] bytes) {
        return Result.lift(unwritten(sibling),
                           (ThrowingFn0<Path>)() -> Files.write(sibling, bytes, StandardOpenOption.CREATE_NEW));
    }

    /// The link and the unlink of the sibling both run, in that order, whether or not the link failed: no sibling is left behind by
    /// a writer that lost. The link's own failure (the typed refusal) is the one reported and an unlink failure that follows a
    /// failed link is dropped, FER: the caller acts on the refusal, and a sibling left behind is never `record.json`. An unlink
    /// failure after a link that worked is reported (the record stays in place).
    private static Result<Unit> linked(Path from, Path to, Fn1<Cause, String> exists) {
        var link = Result.lift(linkFailure(to, exists), (ThrowingFn0<Path>)() -> Files.createLink(to, from));
        var unlink = Result.lift(unwritten(from), (ThrowingRunnable)() -> Files.deleteIfExists(from));

        return link.flatMap(done -> unlink)
                   .map(done -> unit());
    }

    private static Fn1<Cause, Throwable> linkFailure(Path to, Fn1<Cause, String> exists) {
        return thrown -> thrown instanceof FileAlreadyExistsException
                         ? exists.apply(to.getParent().getFileName().toString())
                         : unwritten(to).apply(thrown);
    }

    private static Result<Unit> forced(Path file, Opener opener) {
        return opener.open(file)
                     .flatMap(DiskRecordWriter::forcedAndClosed);
    }

    /// The force and the close both run, in that order, whether or not the force failed: the channel is never left open.
    private static Result<Unit> forcedAndClosed(Channel channel) {
        return Result.all(channel.force(),
                          channel.close())
                     .map((forced, closed) -> unit());
    }

    private static Result<Channel> open(Path file) {
        return Result.lift(unwritten(file),
                           (ThrowingFn0<FileChannel>)() -> FileChannel.open(file, StandardOpenOption.READ))
                     .map(channel -> new Opened(channel, file));
    }

    private static Fn1<Cause, Throwable> unwritten(Path file) {
        return thrown -> UnitError.RecordNotWritten.recordNotWritten(file.toString(),
                                                                     Causes.fromThrowable(thrown).message());
    }

    /// The production channel: a `FileChannel` forced with metadata and closed.
    record Opened(FileChannel channel, Path file) implements Channel {
        @Override
        public Result<Unit> force() {
            return Result.lift(unwritten(file),
                               (ThrowingRunnable)() -> channel.force(true))
                         .map(forced -> unit());
        }

        @Override
        public Result<Unit> close() {
            return Result.lift(unwritten(file), (ThrowingRunnable) channel::close).map(closed -> unit());
        }
    }

    /// The writer over its two durable steps: `write` and `confirm` both end in the marker.
    record Disk(Path tickets, Sync sync, Publish publish) implements RecordWriter {
        @Override
        public Result<Unit> write(TicketId id, RecordBytes bytes) {
            var ticket = tickets.resolve(id.value());

            return writeOnce(ticket,
                             BookPaths.SEALED,
                             bytes.bytes(),
                             UnitError.AlreadySealed::alreadySealed,
                             sync,
                             publish).flatMap(durable -> marked(ticket));
        }

        @Override
        public Result<String> confirm(TicketId id) {
            var ticket = tickets.resolve(id.value());

            return recordBytes(ticket.resolve(BookPaths.SEALED)).flatMap(body -> confirmed(ticket, sync, body));
        }
    }

    record unused() implements DiskRecordWriter {}
}
