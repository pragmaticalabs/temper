package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.entry.AgentError;
import org.pragmatica.temper.v2.agent.entry.EpochStore;

import static org.pragmatica.lang.Result.success;


/// `<state dir>/epoch`: one decimal number. An absent file is none yet (`0`); a file that is not a non-negative number is a
/// failure, never a quiet `0`. A write goes to a sibling and moves over the file, so a kill leaves the old epoch or the new one.
public sealed interface FileEpochStore {
    static EpochStore fileEpochStore(Path dir) {
        return new EpochStore() {
            @Override
            public Result<Long> read() {
                return FileEpochStore.read(dir.resolve("epoch"));
            }

            @Override
            public Result<Unit> write(long epoch) {
                return FileEpochStore.write(dir, epoch);
            }
        };
    }

    private static Result<Long> read(Path file) {
        return Files.exists(file)
               ? load(file)
               : success(0L);
    }

    private static Result<Long> load(Path file) {
        return Result.lift(unusable(file),
                           (ThrowingFn0<String>)() -> Files.readString(file))
                     .flatMap(text -> parse(file,
                                            text.trim()));
    }

    private static Result<Long> parse(Path file, String text) {
        return Result.lift(unusable(file),
                           (ThrowingFn0<Long>)() -> Long.parseLong(text))
                     .flatMap(epoch -> Verify.ensure(epoch,
                                                     Verify.Is::nonNegative,
                                                     AgentError.EpochFile.epochFile(file.toString(),
                                                                                    "negative")));
    }

    private static Result<Unit> write(Path dir, long epoch) {
        return Result.lift(unusable(dir.resolve("epoch")),
                           (ThrowingFn0<Path>)() -> Files.move(Files.writeString(Files.createDirectories(dir).resolve("epoch.tmp"),
                                                                                 epoch + "\n"),
                                                               dir.resolve("epoch"),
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
