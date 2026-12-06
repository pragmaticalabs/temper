package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.entry.AgentError;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.agent.entry.EpochStore;

import static org.pragmatica.lang.Result.success;


/// `<state dir>/epoch`: one decimal number. An absent file is none yet (`0`); a file that is not a non-negative number is a
/// failure, never a quiet `0`. A write goes to a sibling and moves over the file, so a kill leaves the old epoch or the new one.
public sealed interface FileEpochStore {
    String FILE = "epoch";

    static EpochStore fileEpochStore(Path dir) {
        return new EpochStore() {
            @Override
            public Result<Long> read() {
                return FileEpochStore.read(dir);
            }

            @Override
            public Result<Unit> write(long epoch) {
                return FileEpochStore.write(dir, epoch);
            }
        };
    }

    /// The read goes through the host-file seam (`HostAdapters.rootedFiles`, the three-way read: an absent file is `none`, an
    /// unreadable one a failure) and the one number parse (`HostText.number`), as `HostReadGateTest` requires of every read.
    private static Result<Long> read(Path dir) {
        return HostAdapters.rootedFiles(dir)
                           .find("/" + FILE)
                           .flatMap(text -> text.map(body -> HostText.number(FILE, body))
                                                .or(success(0L)));
    }

    private static Result<Unit> write(Path dir, long epoch) {
        return Result.lift(unusable(dir.resolve(FILE)),
                           (ThrowingFn0<Path>)() -> Files.move(Files.writeString(Files.createDirectories(dir).resolve(FILE
                                                                                                                     + ".tmp"),
                                                                                 epoch + "\n"),
                                                               dir.resolve(FILE),
                                                               StandardCopyOption.ATOMIC_MOVE,
                                                               StandardCopyOption.REPLACE_EXISTING))
                     .mapToUnit();
    }

    private static Fn1<Cause, Throwable> unusable(Path file) {
        return thrown -> AgentError.EpochFile.epochFile(file.toString(),
                                                        Causes.fromThrowable(thrown).message());
    }

    record unused() implements FileEpochStore {}
}
