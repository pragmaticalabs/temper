package org.pragmatica.temper.v2.agent.adapter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.UnitIdentities;
import org.pragmatica.temper.v2.agent.book.UnitIdentity;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Result.success;


/// `tickets/<id>/unit.json`: the identity of the started unit, written once at start beside `grant.json` (the design says "recorded
/// at start" and names no file: MARKED GUESS G8). The write is the record's own (`DiskRecordWriter.writeOnce`: unique sibling,
/// synced, hard-linked, directory synced), so two starts of one ticket leave the first identity and refuse the second
/// (`AlreadyRecorded`). The read is three-way: present, proven absent, or a failure; an unreadable file is never an absent one.
public sealed interface UnitIdentityFile {
    static UnitIdentities unitIdentityFile(Path tickets) {
        return new OnDisk(tickets);
    }

    record OnDisk(Path tickets) implements UnitIdentityFile, UnitIdentities {
        public OnDisk(Path tickets) {
            this.tickets = tickets;
            Components.nonNull(this);
        }

        @Override
        public Result<Option<UnitIdentity>> find(TicketId id) {
            return HostAdapters.rootedFiles(tickets.resolve(id.value()))
                               .find("/" + BookPaths.UNIT)
                               .flatMap(UnitIdentityFile::identityOf);
        }

        @Override
        public Result<Unit> record(TicketId id, UnitIdentity identity) {
            return BookStores.MAPPER.writeAsString(identity).flatMap(text -> written(id, text));
        }

        private Result<Unit> written(TicketId id, String text) {
            return DiskRecordWriter.writeOnce(tickets.resolve(id.value()),
                                              BookPaths.UNIT,
                                              text.getBytes(StandardCharsets.UTF_8),
                                              UnitIdentityFile::recorded,
                                              DiskRecordWriter.synced(DiskRecordWriter.channels()),
                                              DiskRecordWriter.published(DiskRecordWriter.channels(),
                                                                         UnitIdentityFile::recorded));
        }
    }

    private static Cause recorded(String ticket) {
        return UnitError.AlreadyRecorded.alreadyRecorded(ticket, BookPaths.UNIT);
    }

    private static Result<Option<UnitIdentity>> identityOf(Option<String> text) {
        return text.map(UnitIdentityFile::someIdentity)
                   .or(success(none()));
    }

    private static Result<Option<UnitIdentity>> someIdentity(String body) {
        return BookStores.MAPPER.readString(body, UnitIdentity.class).map(Option::some);
    }
}
