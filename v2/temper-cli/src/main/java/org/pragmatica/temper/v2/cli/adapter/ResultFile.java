package org.pragmatica.temper.v2.cli.adapter;

import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Functions.ThrowingFn2;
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

    static Result<Unit> write(Path target, WaitResult result) {
        return write(target, result, REAL);
    }

    static Result<Unit> write(Path target, WaitResult result, Opener opener) {
        return ProtocolJson.mapper()
                           .writeAsString(result)
                           .flatMap(json -> store(target, json, opener));
    }

    private static Result<Unit> store(Path target, String json, Opener opener) {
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

                               Files.move(temp,
                                          target,
                                          StandardCopyOption.ATOMIC_MOVE,
                                          StandardCopyOption.REPLACE_EXISTING);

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
