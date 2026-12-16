package org.pragmatica.temper.v2.agent.adapter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.unit.ExitFacts;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.Loaded;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// `tickets/<id>/exit-facts.json`: the exit facts of the unit, written once before the seal's stop (`ExitFacts`), by the record's own writer (`DiskRecordWriter.writeOnce`: unique sibling, synced, hard-linked, directory synced), exactly as `unit.json` is.
/// The read is three-way: present, proven absent, or a failure. The file holds text only (a time is its RFC 3339 text, none is empty, a span is its milliseconds, none is -1), so the facts do not depend on the mapper's reading of the unit layer's types.
public record ExitFactsFile(Path tickets) implements ExitFacts {
    public ExitFactsFile(Path tickets) {
        this.tickets = tickets;
        Components.nonNull(this);
    }

    public static ExitFacts exitFactsFile(Path tickets) {
        return new ExitFactsFile(tickets);
    }

    /// What the file holds: the whole `Loaded`, as text.
    public record Stored(String unit,
                         String activeState,
                         String subState,
                         String result,
                         String execMainCode,
                         int execMainStatus,
                         String execMainStart,
                         String execMainExit,
                         String fragmentPath,
                         String invocationId,
                         String controlGroup,
                         long timeoutStopMillis) {}

    @Override
    public Result<Option<Loaded>> find(TicketId id) {
        return HostAdapters.rootedFiles(tickets.resolve(id.value()))
                           .find("/" + BookPaths.EXIT_FACTS)
                           .flatMap(ExitFactsFile::loadedOf);
    }

    @Override
    public Result<Unit> record(TicketId id, Loaded status) {
        return BookStores.MAPPER.writeAsString(stored(status)).flatMap(text -> written(id, text));
    }

    private Result<Unit> written(TicketId id, String text) {
        return DiskRecordWriter.writeOnce(tickets.resolve(id.value()),
                                          BookPaths.EXIT_FACTS,
                                          text.getBytes(StandardCharsets.UTF_8),
                                          ExitFactsFile::recorded,
                                          DiskRecordWriter.synced(DiskRecordWriter.channels()),
                                          DiskRecordWriter.published(DiskRecordWriter.channels(),
                                                                     ExitFactsFile::recorded));
    }

    private static Cause recorded(String ticket) {
        return UnitError.AlreadyRecorded.alreadyRecorded(ticket, BookPaths.EXIT_FACTS);
    }

    private static Stored stored(Loaded status) {
        return new Stored(status.unit(),
                          status.activeState(),
                          status.subState(),
                          status.result(),
                          status.execMainCode(),
                          status.execMainStatus(),
                          status.execMainStart().map(UtcInstant::text).or(""),
                          status.execMainExit().map(UtcInstant::text).or(""),
                          status.fragmentPath(),
                          status.invocationId(),
                          status.controlGroup(),
                          status.timeoutStop().map(Duration::toMillis).or(-1L));
    }

    private static Result<Option<Loaded>> loadedOf(Option<String> text) {
        return text.map(body -> BookStores.MAPPER.readString(body, Stored.class)
                                                 .flatMap(ExitFactsFile::loaded)
                                                 .map(Option::some))
                   .or(success(none()));
    }

    private static Result<Loaded> loaded(Stored stored) {
        return time(stored.execMainStart()).flatMap(start -> time(stored.execMainExit()).map(exit -> loaded(stored,
                                                                                                            start,
                                                                                                            exit)));
    }

    private static Loaded loaded(Stored stored, Option<UtcInstant> start, Option<UtcInstant> exit) {
        return new Loaded(stored.unit(),
                          stored.activeState(),
                          stored.subState(),
                          stored.result(),
                          stored.execMainCode(),
                          stored.execMainStatus(),
                          start,
                          exit,
                          stored.fragmentPath(),
                          stored.invocationId(),
                          stored.controlGroup(),
                          stored.timeoutStopMillis() < 0
                          ? none()
                          : some(Duration.ofMillis(stored.timeoutStopMillis())));
    }

    private static Result<Option<UtcInstant>> time(String text) {
        return text.isEmpty()
               ? success(none())
               : UtcInstant.utcInstant(text).map(Option::some);
    }
}
