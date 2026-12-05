package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.TicketBytes;
import org.pragmatica.temper.v2.protocol.record.TicketId;

/// The ticket directories of a temp dir as `TicketFiles`: what the agent reads of `~/.temper/tickets`, for the tests that write the
/// record to a real disk and read it back.
record DiskTickets(Path dir) implements TicketBytes {
    @Override
    public Result<List<TicketId>> tickets() {
        return Result.lift(Causes::fromThrowable, (ThrowingFn0<List<TicketId>>) () -> names(dir));
    }

    @Override
    public Result<Option<String>> find(TicketId id, String file) {
        return Result.lift(Causes::fromThrowable, (ThrowingFn0<Option<String>>) () -> read(dir.resolve(id.value()).resolve(file)));
    }

    @Override
    public Result<Option<byte[]>> findBytes(TicketId id, String file) {
        return Result.lift(Causes::fromThrowable, (ThrowingFn0<Option<byte[]>>) () -> readBytes(dir.resolve(id.value()).resolve(file)));
    }

    private static List<TicketId> names(Path dir) throws IOException {
        try (Stream<Path> list = Files.list(dir)) {
            return list.map(path -> TicketId.fromWire(path.getFileName().toString())).toList();
        }
    }

    private static Option<String> read(Path file) throws IOException {
        return Files.isRegularFile(file)
               ? Option.some(Files.readString(file))
               : Option.none();
    }

    private static Option<byte[]> readBytes(Path file) throws IOException {
        return Files.isRegularFile(file)
               ? Option.some(Files.readAllBytes(file))
               : Option.none();
    }
}
