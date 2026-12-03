package org.pragmatica.temper.v2.agent.book;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.option;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// R12-8, D761: the agent's job book, `book = sum b(accept.json or grant.json, not sealed)`. A sealed ticket is out whatever
/// files it keeps; a ticket with both files counts once, by its `accept.json` (the grant states the same `b`); a directory with
/// neither is out. Only a ticket with a grant is `running`, so only it names a job cgroup for the residue.
///
/// G-h (IB1 idempotence, D458): the book is keyed by ticket id, so it holds each id at most once and no sum counts an id twice;
/// a second entry for an id cannot be built (`jobBook(List)` fails on it). The keying is held in the type: a final class with a
/// private constructor, and no factory that takes keys, so every key is its entry's own `id()`.
public final class JobBook {
    private static final Cause DUPLICATE_ID = Causes.cause("The job book holds each ticket id at most once");

    private final Map<TicketId, BookEntry> byId;

    private JobBook(Map<TicketId, BookEntry> byId) {
        this.byId = Collections.unmodifiableMap(byId);
    }

    /// The entries keyed by their ids; two entries for one id are a failure, never a book that counts the id twice.
    public static Result<JobBook> jobBook(List<BookEntry> entries) {
        return Verify.ensure(entries, JobBook::distinctIds, DUPLICATE_ID)
                     .map(JobBook::indexed)
                     .map(keyed -> jobBook(keyed));
    }

    /// Reads every ticket directory; one that cannot be read fails the book.
    public static Result<JobBook> jobBook(TicketStore store) {
        return store.tickets()
                    .flatMap(ids -> entries(store, ids))
                    .flatMap(JobBook::jobBook);
    }

    /// The entries in the order they were read.
    public List<BookEntry> entries() {
        return List.copyOf(byId.values());
    }

    /// The entry the book holds for `id`, if any.
    public Option<BookEntry> find(TicketId id) {
        return option(byId.get(id));
    }

    public long sum() {
        return entries().stream()
                      .mapToLong(BookEntry::budget)
                      .sum();
    }

    public List<String> jobCgroups() {
        return entries().stream()
                      .filter(BookEntry::running)
                      .map(BookEntry::cgroup)
                      .toList();
    }

    private static JobBook jobBook(Map<TicketId, BookEntry> byId) {
        return new JobBook(byId);
    }

    private static boolean distinctIds(List<BookEntry> entries) {
        return entries.stream()
                      .map(BookEntry::id)
                      .distinct()
                      .count() == entries.size();
    }

    private static Map<TicketId, BookEntry> indexed(List<BookEntry> entries) {
        return entries.stream()
                      .collect(Collectors.toMap(BookEntry::id,
                                                Function.identity(),
                                                (first, second) -> first,
                                                LinkedHashMap::new));
    }

    private static Result<List<BookEntry>> entries(TicketStore store, List<TicketId> ids) {
        return Result.allOf(ids.stream().map(id -> entry(store, id)).toList()).map(JobBook::present);
    }

    private static List<BookEntry> present(List<Option<BookEntry>> found) {
        return found.stream()
                    .flatMap(Option::stream)
                    .toList();
    }

    private static Result<Option<BookEntry>> entry(TicketStore store, TicketId id) {
        return store.sealed(id)
                    .flatMap(sealed -> unlessSealed(store, id, sealed));
    }

    private static Result<Option<BookEntry>> unlessSealed(TicketStore store, TicketId id, boolean sealed) {
        return sealed
               ? success(none())
               : unsealed(store, id);
    }

    private static Result<Option<BookEntry>> unsealed(TicketStore store, TicketId id) {
        return Result.all(store.accept(id),
                          store.grant(id))
                     .flatMap((accept, grant) -> entryOf(id, accept, grant));
    }

    /// A ticket with a grant is running, whatever else it keeps; with both files the entry states the accept's `seq` and `b`.
    private static Result<Option<BookEntry>> entryOf(TicketId id,
                                                     Option<AcceptRecord> accept,
                                                     Option<GrantBudget> grant) {
        return accept.map(record -> stated(id,
                                           some(record.seq()),
                                           record.b(),
                                           grant.isPresent()))
                     .or(() -> grantOnly(id, grant));
    }

    private static Result<Option<BookEntry>> grantOnly(TicketId id, Option<GrantBudget> grant) {
        return grant.map(stated -> stated(id,
                                          none(),
                                          stated.b(),
                                          true))
                    .or(success(none()));
    }

    private static Result<Option<BookEntry>> stated(TicketId id, Option<Long> seq, long budget, boolean running) {
        return BookEntry.bookEntry(id, seq, budget, running).map(Option::some);
    }
}
