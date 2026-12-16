package org.pragmatica.temper.v2.agent.adapter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.ProbeOutcome;
import org.pragmatica.temper.v2.agent.book.ProbeStore;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;


/// `tickets/<id>/docker-probe`: the docker probe outcome of the ticket (#414), written once by the record's own writer (`DiskRecordWriter.writeOnce`: unique sibling, synced, hard-linked into
/// place), so a restarted agent finds the outcome the ticket started under and the seal reads the same one. The read is three-way: present, proven absent, or a failure.
public record ProbeFile(Path tickets) implements ProbeStore {
    public ProbeFile(Path tickets) {
        this.tickets = tickets;
        Components.nonNull(this);
    }

    public static ProbeStore probeFile(Path tickets) {
        return new ProbeFile(tickets);
    }

    @Override
    public Result<Option<ProbeOutcome>> find(TicketId id) {
        return HostAdapters.rootedFiles(tickets.resolve(id.value()))
                           .find("/" + BookPaths.DOCKER_PROBE)
                           .flatMap(ProbeFile::outcomeOf);
    }

    @Override
    public Result<Unit> record(TicketId id, ProbeOutcome outcome) {
        return BookStores.MAPPER.writeAsString(new Stored(outcome.kind().text(),
                                                          outcome.reason())).flatMap(text -> written(id, text));
    }

    /// What the file holds: text only (the kind's wire text and the reason).
    public record Stored(String kind, String reason) {}

    private Result<Unit> written(TicketId id, String text) {
        return DiskRecordWriter.writeOnce(tickets.resolve(id.value()),
                                          BookPaths.DOCKER_PROBE,
                                          text.getBytes(StandardCharsets.UTF_8),
                                          ProbeFile::recorded,
                                          DiskRecordWriter.synced(DiskRecordWriter.channels()),
                                          DiskRecordWriter.published(DiskRecordWriter.channels(), ProbeFile::recorded));
    }

    private static Cause recorded(String ticket) {
        return UnitError.AlreadyRecorded.alreadyRecorded(ticket, BookPaths.DOCKER_PROBE);
    }

    private static Result<Option<ProbeOutcome>> outcomeOf(Option<String> text) {
        return text.map(body -> BookStores.MAPPER.readString(body, Stored.class)
                                                 .flatMap(stored -> ProbeOutcome.of(stored.kind(),
                                                                                    stored.reason()))
                                                 .map(Option::some))
                   .or(success(Option.none()));
    }
}
