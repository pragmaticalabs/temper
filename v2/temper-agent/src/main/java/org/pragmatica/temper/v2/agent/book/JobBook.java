package org.pragmatica.temper.v2.agent.book;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;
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

    /// An `accept.json` that states another ticket's id than its directory's name: the file is misfiled or its writer is wrong,
    /// and neither id can be trusted with the budget it states.
    public record IdDisagrees(String directory, String stated, String message) implements Cause {
        private static final Fn2<IdDisagrees, String, String> FACTORY = Causes.forTwoValues("accept.json in ticket directory %s states id %s",
                                                                                            IdDisagrees::new);

        public IdDisagrees(String directory, String stated, String message) {
            this.directory = directory;
            this.stated = stated;
            this.message = message;
            Components.nonNull(this);
        }

        public static IdDisagrees idDisagrees(String directory, String stated) {
            return FACTORY.apply(directory, stated);
        }
    }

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

    /// The budgets of the jobs that are not in the small slot: what `H - book` subtracts.
    public long ordinary() {
        return sum() - slotted();
    }

    /// The budgets of the jobs taken in the small slot (temper#624).
    public long slotted() {
        return entries().stream()
                      .filter(BookEntry::slot)
                      .mapToLong(BookEntry::budget)
                      .sum();
    }

    /// What the tickets whose unit has not started are booked for: they use no memory yet. A grant is not a start: the source of a granted
    /// ticket is prepared for minutes before its unit exists.
    public Result<Long> unstarted(TicketStore store) {
        return Result.allOf(entries().stream().map(entry -> unstarted(store, entry)).toList()).map(JobBook::total);
    }

    private static Result<Long> unstarted(TicketStore store, BookEntry entry) {
        return store.started(entry.id())
                    .map(started -> started
                                    ? 0L
                                    : entry.budget());
    }

    private static long total(List<Long> budgets) {
        return budgets.stream()
                      .mapToLong(Long::longValue)
                      .sum();
    }

    public List<String> jobCgroups(AgentCgroup agent) {
        return entries().stream()
                      .filter(BookEntry::running)
                      .map(entry -> entry.cgroup(agent))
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

    /// A settled ticket (sealed, or cleaned) is not in the book, and is not read to find that out (#258).
    private static Result<Option<BookEntry>> entry(TicketStore store, TicketId id) {
        return store.settled(id)
               ? success(none())
               : unsettled(store, id);
    }

    private static Result<Option<BookEntry>> unsettled(TicketStore store, TicketId id) {
        return store.sealed(id)
                    .flatMap(sealed -> unlessSealed(store, id, sealed));
    }

    private static Result<Option<BookEntry>> unlessSealed(TicketStore store, TicketId id, boolean sealed) {
        return sealed
               ? success(none())
               : unsealed(store, id);
    }

    private static Result<Option<BookEntry>> unsealed(TicketStore store, TicketId id) {
        return Result.all(store.accept(id).flatMap(accept -> named(id, accept)),
                          store.grant(id))
                     .flatMap((accept, grant) -> entryOf(id, accept, grant));
    }

    /// D448: an `accept.json` is the accept of the ticket whose directory holds it; one that states another id is unreadable,
    /// whatever `TicketStore` read it.
    private static Result<Option<AcceptRecord>> named(TicketId id, Option<AcceptRecord> accept) {
        return accept.map(record -> owned(id, record))
                     .or(success(none()));
    }

    private static Result<Option<AcceptRecord>> owned(TicketId id, AcceptRecord record) {
        return Verify.ensure(record,
                             stated -> stated.id()
                                             .equals(id),
                             IdDisagrees.idDisagrees(id.value(),
                                                     record.id().value()))
                     .map(Option::some);
    }

    /// A ticket with a grant is running, whatever else it keeps; with both files the entry states the accept's `seq` and `b`.
    private static Result<Option<BookEntry>> entryOf(TicketId id,
                                                     Option<AcceptRecord> accept,
                                                     Option<GrantBudget> grant) {
        return accept.map(record -> stated(id,
                                           some(record.seq()),
                                           record.b(),
                                           grant.isPresent()).map(found -> marked(found, record)))
                     .or(() -> grantOnly(id, grant));
    }

    private static Option<BookEntry> marked(Option<BookEntry> entry, AcceptRecord record) {
        return entry.map(found -> found.inSlot(record.slot().or(false)));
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
