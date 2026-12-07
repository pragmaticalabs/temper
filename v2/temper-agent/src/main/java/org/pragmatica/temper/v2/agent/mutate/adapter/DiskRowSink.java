package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.mutate.RowSink;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;


/// MU1: a finished mutant's row is `rows/<mid>.json`, written to a temp file, fsynced, and renamed into place, so a reader sees a whole
/// row or none. Marked guess (G4): the row is `{id, outcome}`, the outcome in its wire text; the directory is not fsynced.
public record DiskRowSink(Path rows) implements RowSink {
    private static final JsonMapper MAPPER = ProtocolJson.mapper();

    private static final Fn1<Cause, String> NOT_PLAIN = Causes.forOneValue("A row's id must be a plain file name: %s");

    public DiskRowSink(Path rows) {
        this.rows = rows.normalize();
        Components.nonNull(this);
    }

    public static DiskRowSink diskRowSink(Path rows) {
        return new DiskRowSink(rows);
    }

    @Override
    public Result<Unit> seal(MutantRow row) {
        return Verify.ensure(rows.resolve(row.id() + ".json").normalize(),
                             target -> rows.equals(target.getParent()),
                             _ -> NOT_PLAIN.apply(row.id()))
                     .flatMap(target -> MAPPER.writeAsString(RowFile.rowFile(row.id(),
                                                                             row.outcome().text())).flatMap(text -> durable(target,
                                                                                                                            text)));
    }

    private static Result<Unit> durable(Path target, String text) {
        var temp = target.resolveSibling(target.getFileName() + ".tmp");

        return Result.lift(Causes::fromThrowable,
                           () -> Files.createDirectories(target.getParent()))
                     .flatMap(_ -> synced(temp, text))
                     .flatMap(_ -> Result.lift(Causes::fromThrowable,
                                               () -> Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE)))
                     .map(_ -> Unit.unit());
    }

    private static Result<Unit> synced(Path temp, String text) {
        return Result.lift(Causes::fromThrowable,
                           () -> FileChannel.open(temp,
                                                  StandardOpenOption.CREATE,
                                                  StandardOpenOption.TRUNCATE_EXISTING,
                                                  StandardOpenOption.WRITE))
                     .flatMap(channel -> closed(channel,
                                                written(channel,
                                                        ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8))).flatMap(_ -> Result.lift(Causes::fromThrowable,
                                                                                                                                         () -> channel.force(true)))));
    }

    /// Every byte is written: a channel write may take fewer than it was given, so the write repeats until the buffer is empty.
    private static Result<Unit> written(FileChannel channel, ByteBuffer buffer) {
        var done = Result.unitResult();

        while (done.isSuccess() && buffer.hasRemaining()) {
            done = Result.lift(Causes::fromThrowable, () -> channel.write(buffer)).map(_ -> Unit.unit());
        }

        return done;
    }

    /// The channel is closed on every way out of the write: the failure of the write is the one returned, a close that fails after
    /// a good write is the failure.
    private static Result<Unit> closed(FileChannel channel, Result<Unit> outcome) {
        return Result.lift(Causes::fromThrowable, channel::close).fold(closeFailure -> outcome.flatMap(_ -> closeFailure.<Unit> result()),
                                                                       _ -> outcome);
    }

    /// The row's file shape.
    record RowFile(String id, String outcome) {
        public RowFile(String id, String outcome) {
            this.id = id;
            this.outcome = outcome;
            Components.nonNull(this);
        }

        public static RowFile rowFile(String id, String outcome) {
            return new RowFile(id, outcome);
        }
    }
}
