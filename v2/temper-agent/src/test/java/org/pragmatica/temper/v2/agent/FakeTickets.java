package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.TicketBytes;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.protocol.record.TicketId;

/// An in-memory ticket directory listing (`TicketFiles`): the files of each ticket directory by name, and the reads that cannot be answered.
final class FakeTickets implements TicketBytes {
    private final Map<TicketId, Map<String, String>> dirs = new LinkedHashMap<>();
    private final Set<String> unreadable = new TreeSet<>();
    private boolean listingUnreadable;

    static FakeTickets empty() {
        return new FakeTickets();
    }

    static TicketId id(String value) {
        return TicketId.fromWire(value);
    }

    FakeTickets accepted(String id, long seq, long b) {
        return file(id, BookPaths.ACCEPT, BookStores.acceptText(AcceptRecord.acceptRecord(id(id), seq, b)).unwrap());
    }

    FakeTickets granted(String id, long b) {
        return file(id, BookPaths.GRANT, "{\"epoch\":1,\"answer_seq\":3,\"b\":" + b + "}");
    }

    FakeTickets sealed(String id) {
        return file(id, BookPaths.SEALED, "{}").file(id, BookPaths.DURABLE, "");
    }

    FakeTickets bare(String id) {
        dirs.computeIfAbsent(id(id), key -> new LinkedHashMap<>());
        return this;
    }

    FakeTickets file(String id, String name, String text) {
        bare(id);
        dirs.get(id(id)).put(name, text);
        return this;
    }

    FakeTickets unreadable(String id, String name) {
        bare(id);
        unreadable.add(id + "/" + name);
        return this;
    }

    FakeTickets unreadableListing() {
        listingUnreadable = true;
        return this;
    }

    @Override
    public Result<List<TicketId>> tickets() {
        return listingUnreadable
               ? HostError.Unreadable.unreadable("tickets", "denied").result()
               : Result.success(new ArrayList<>(dirs.keySet()));
    }

    @Override
    public Result<Option<String>> find(TicketId id, String file) {
        return unreadable.contains(id.value() + "/" + file)
               ? HostError.Unreadable.unreadable(id.value() + "/" + file, "denied").result()
               : Result.success(Option.option(dirs.getOrDefault(id, Map.of()).get(file)));
    }

    @Override
    public Result<Option<byte[]>> findBytes(TicketId id, String file) {
        return find(id, file).map(text -> text.map(body -> body.getBytes(StandardCharsets.UTF_8)));
    }
}
