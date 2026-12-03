package org.pragmatica.temper.v2.agent.book;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;


/// R12-8, D761: the agent's job book, `book = sum b(accept.json or grant.json, not sealed)`. A sealed ticket is out whatever
/// files it keeps; a ticket with both files counts once, by its `accept.json` (the grant states the same `b`); a directory with
/// neither is out. Only a ticket with a grant is `running`, so only it names a job cgroup for the residue.
public record JobBook(List<BookEntry> entries) {
    public JobBook(List<BookEntry> entries) {
        entries = List.copyOf(entries);
        this.entries = entries;
        Components.nonNull(this);
    }

    public static JobBook jobBook(List<BookEntry> entries) {
        return new JobBook(entries);
    }

    /// Reads every ticket directory; one that cannot be read fails the book.
    public static Result<JobBook> jobBook(TicketStore store) {
        return store.tickets()
                    .flatMap(ids -> Result.allOf(ids.stream().map(id -> entry(store, id)).toList()))
                    .map(found -> jobBook(found.stream().flatMap(Option::stream).toList()));
    }

    public long sum() {
        return entries.stream()
                      .mapToLong(BookEntry::budget)
                      .sum();
    }

    public List<String> jobCgroups() {
        return entries.stream()
                      .filter(BookEntry::running)
                      .map(entry -> BookPaths.jobCgroup(entry.id()))
                      .toList();
    }

    private static Result<Option<BookEntry>> entry(TicketStore store, TicketId id) {
        return store.sealed(id)
                    .flatMap(sealed -> sealed
                                       ? success(Option.<BookEntry> none())
                                       : unsealed(store, id));
    }

    private static Result<Option<BookEntry>> unsealed(TicketStore store, TicketId id) {
        return store.accept(id)
                    .flatMap(accept -> accept.fold(() -> granted(store, id),
                                                   record -> stated(id,
                                                                    record.b(),
                                                                    false)));
    }

    private static Result<Option<BookEntry>> granted(TicketStore store, TicketId id) {
        return store.grant(id)
                    .flatMap(grant -> grant.fold(() -> success(Option.<BookEntry> none()),
                                                 stated -> stated(id,
                                                                  stated.b(),
                                                                  true)));
    }

    private static Result<Option<BookEntry>> stated(TicketId id, long budget, boolean running) {
        return BookEntry.bookEntry(id, budget, running).map(Option::some);
    }
}
