package org.pragmatica.temper.v2.cli.adapter;

import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.CopyOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Functions.ThrowingFn2;
import org.pragmatica.lang.Functions.ThrowingFn3;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;


/// The result file of `temper wait` (D:1394-1405), written whole or not at all: the JSON goes to `<file>.tmp` in the same
/// directory, is forced to disk, and is renamed over the target in one atomic move. A reader that finds the file finds all of
/// it; a directory with only a `.tmp` holds no result.
public sealed interface ResultFile {
    /// How a file is opened: the seam a test records the `force` calls through; production opens the real channel.
    interface Opener extends ThrowingFn2<FileChannel, Path, OpenOption[]> {}

    Opener REAL = (path, options) -> FileChannel.open(path, options);

    /// How the temp file is moved over the target: the seam a test records the move options through; production moves for real.
    interface Mover extends ThrowingFn3<Path, Path, Path, CopyOption[]> {}

    Mover REAL_MOVE = (from, to, options) -> Files.move(from, to, options);

    static Result<Unit> write(Path target, WaitResult result) {
        return write(target, result, REAL);
    }

    static Result<Unit> write(Path target, WaitResult result, Opener opener) {
        return write(target, result, opener, REAL_MOVE);
    }

    static Result<Unit> write(Path target, WaitResult result, Opener opener, Mover mover) {
        return ProtocolJson.mapper()
                           .writeAsString(result)
                           .flatMap(json -> store(target, json, opener, mover));
    }

    private static Result<Unit> store(Path target, String json, Opener opener, Mover mover) {
        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<Path>)() -> {
                               var dir = Files.createDirectories(target.toAbsolutePath().getParent());
                               var temp = dir.resolve(target.getFileName() + ".tmp");

                               try (var channel = opener.apply(temp,
                                                               new OpenOption[]{StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE})) {
                               var bytes = ByteBuffer.wrap(json.getBytes(StandardCharsets.UTF_8));

                               while (bytes.hasRemaining()) {
                               channel.write(bytes);
                           }

                               channel.force(true);
                           }

                               mover.apply(temp,
                                           target,
                                           new CopyOption[]{StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING});

                               return dir;
                           })
                     .flatMap(dir -> synced(dir, opener))
                     .mapToUnit();
    }

    /// The rename is in the directory entry, not in the file: the directory is forced too, and only then is the file reported
    /// written (a failed sync is a failure; the file may exist, it is not claimed durable).
    private static Result<Path> synced(Path dir, Opener opener) {
        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<Path>)() -> {
                               try (var channel = opener.apply(dir, new OpenOption[]{StandardOpenOption.READ})) {
                               channel.force(true);
                           }

                               return dir;
                           });
    }

    record unused() implements ResultFile {}
}
