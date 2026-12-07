package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.upload.AckHandler;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.TicketBytes;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Unit.unit;
import static org.pragmatica.lang.Result.success;


/// The production `TicketBytes`: the text reads are the `TicketFiles`' (`DiskTickets`), and the bytes of a file are the file as it is on the
/// disk, read whole by `HostAdapters.bytes` once the host has said the file is there (`HostFiles.present`: three-way, so a file that
/// cannot be seen is a failure and never "absent"). The hash of a sealed record (`SealedHashes`) is taken from these bytes.
/// Inverse pair: `DiskRecordWriter` writes the record's bytes and reads them back to force them; this reads them back to hash them, and
/// carries the same discipline (a read that fails is a failure naming the file, never an empty record).
public record DiskTicketBytes(TicketFiles files, HostFiles host, Path root, String dir) implements TicketBytes {
    private static final Path FILESYSTEM_ROOT = Path.of("/");

    public DiskTicketBytes(TicketFiles files, HostFiles host, Path root, String dir) {
        this.files = files;
        this.host = host;
        this.root = root;
        this.dir = dir;
        Components.nonNull(this);
    }

    public static DiskTicketBytes diskTicketBytes(TicketFiles files, HostFiles host, Path root, String dir) {
        return new DiskTicketBytes(files, host, root, dir);
    }

    @Override
    public Result<List<TicketId>> tickets() {
        return files.tickets();
    }

    @Override
    public Result<Option<String>> find(TicketId id, String file) {
        return files.find(id, file);
    }

    /// A poll begins: the listing is read once, and each ticket not yet settled is read to find out whether it is (`classified`). A settled ticket is read here once, and by no later poll while its directory is unchanged.
    /// A ticket that cannot be classified (a failed read) stays unsettled, so the poll's own reads of it fail as they always did.
    @Override
    public Result<Unit> refresh() {
        return files.refresh()
                    .flatMap(done -> files.tickets())
                    .flatMap(ids -> Result.allOf(ids.stream()
                                                    .filter(id -> !files.settled(id))
                                                    .map(this::classified)
                                                    .toList()))
                    .mapToUnit();
    }

    @Override
    public boolean settled(TicketId id) {
        return files.settled(id);
    }

    @Override
    public Option<String> settledHash(TicketId id) {
        return files.settledHash(id);
    }

    @Override
    public Option<Instant> acknowledgedAt(TicketId id) {
        return files.acknowledgedAt(id);
    }

    @Override
    public Option<Instant> born(TicketId id) {
        return files.born(id);
    }

    private Result<Unit> classified(TicketId id) {
        return present(id, BookPaths.DURABLE).flatMap(durable -> durable
                                                                 ? stored(id)
                                                                 : cleaned(id))
                      .fold(cause -> success(unit()),
                            Result::success);
    }

    /// Sealed, stored by the controller and with its archive: nothing is left but the ack.
    private Result<Unit> stored(TicketId id) {
        return Result.all(present(id, UploadPaths.UPLOADED), present(id, UploadPaths.ARCHIVE)).flatMap((uploaded, archived) -> uploaded && archived
                                                                                                                               ? hashed(id)
                                                                                                                               : success(unit()));
    }

    private Result<Unit> hashed(TicketId id) {
        return Result.all(findBytes(id, BookPaths.SEALED), acceptedAt(id)).flatMap((found, born) -> found.map(body -> RecordDigest.sha256(body).map(hash -> files.settle(id,
                                                                                                                                                                         some(hash),
                                                                                                                                                                         born)))
                                                                                                         .or(() -> success(unit())));
    }

    /// `accept.json`'s modification time, read here once for the ticket being classified: the collector dates the ticket's collection by it (`GcTickets`), and no later poll reads it (`TicketIndex`). `none` where the ticket has no `accept.json`.
    private Result<Option<Instant>> acceptedAt(TicketId id) {
        var path = dir + "/" + id.value() + "/" + BookPaths.ACCEPT;

        return host.present(path)
                   .flatMap(present -> present
                                       ? Result.lift(thrown -> HostAdapters.failure(thrown, path),
                                                     () -> Files.getLastModifiedTime(root.resolve(FILESYSTEM_ROOT.relativize(Path.of(path))),
                                                                                     LinkOption.NOFOLLOW_LINKS)
                                                                .toInstant())
                                               .map(Option::some)
                                       : success(none()));
    }

    /// Not sealed and none of the ack's files in the directory: acknowledged and cleaned (the collector's own reading, `GcTickets`).
    private Result<Unit> cleaned(TicketId id) {
        return Result.allOf(AckHandler.DELETE_ORDER.stream().map(name -> present(id, name)).toList()).map(found -> found.stream()
                                                                                                                        .noneMatch(Boolean::booleanValue)
                                                                                                                   ? files.settle(id,
                                                                                                                                  none(),
                                                                                                                                  none())
                                                                                                                   : unit());
    }

    private Result<Boolean> present(TicketId id, String file) {
        return host.present(dir + "/" + id.value() + "/" + file);
    }

    @Override
    public Result<Option<byte[]>> findBytes(TicketId id, String file) {
        var path = dir + "/" + id.value() + "/" + file;

        return host.present(path)
                   .flatMap(present -> present
                                       ? read(path).map(Option::some)
                                       : success(none()));
    }

    private Result<byte[]> read(String path) {
        return HostAdapters.bytes(root.resolve(FILESYSTEM_ROOT.relativize(Path.of(path))),
                                  thrown -> Unreadable.unreadable(path,
                                                                  Causes.fromThrowable(thrown).message()));
    }
}
