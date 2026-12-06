package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.TicketBytes;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Option.none;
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
