package org.pragmatica.temper.v2.agent.adapter;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.TicketCreation;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.seam.HostDirectory;
import org.pragmatica.temper.v2.agent.seam.HostError.Absent;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostState;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;


/// The production `TicketFiles`: `<dir>/<id>/<file>` on the host (`dir` is `tickets` under the state directory, D448, D1023). Both
/// reads are three-way: a tickets directory the host proves absent is an empty book (a host that has accepted nothing), one that
/// cannot be listed is a failure; a directory whose name is not a ticket id is skipped and logged.
/// The listing is read once per poll (`refresh` begins a poll, and every read after it shares the listing), and a ticket proven settled is remembered (`TicketIndex`): the work of a quiet poll does not
/// grow with the tickets the agent is done with (#258).
public final class DiskTickets implements TicketFiles {
    private final HostDirectory directories;
    private final HostFiles files;
    private final String dir;
    private final Consumer<String> log;
    private final Set<String> reported = ConcurrentHashMap.newKeySet();
    private final TicketIndex index = TicketIndex.ticketIndex();

    private DiskTickets(HostDirectory directories, HostFiles files, String dir, Consumer<String> log) {
        this.log = log;
        this.directories = directories;
        this.files = files;
        this.dir = dir;
    }

    public static DiskTickets diskTickets(HostDirectory directories, HostFiles files, String dir) {
        return diskTickets(directories, files, dir, System.err::println);
    }

    public static DiskTickets diskTickets(HostDirectory directories,
                                          HostFiles files,
                                          String dir,
                                          Consumer<String> log) {
        return new DiskTickets(directories, files, dir, log);
    }

    @Override
    public Result<List<TicketId>> tickets() {
        return index.cached()
                    .map(Result::success)
                    .or(this::listed);
    }

    private Result<List<TicketId>> listed() {
        var read = index.generation();

        return directories.entries(dir)
                          .fold(cause -> cause instanceof Absent
                                         ? success(List.<HostDirectory.Entry> of())
                                         : cause.<List<HostDirectory.Entry>> result(),
                                found -> success(found))
                          .map(this::ticketEntries)
                          .map(kept -> index.offer(read,
                                                   kept.stream().map(entry -> TicketId.fromWire(entry.name())).toList(),
                                                   kept.stream().map(HostDirectory.Entry::modified).toList()));
    }

    /// The entries that are ticket ids; a stray one is skipped and named in the log once while it stays (C-V274): it never stops the listing of the tickets beside it.
    private List<HostDirectory.Entry> ticketEntries(List<HostDirectory.Entry> found) {
        var names = found.stream().map(HostDirectory.Entry::name).collect(Collectors.toSet());

        reported.retainAll(names);

        return found.stream()
                    .filter(this::isTicket)
                    .toList();
    }

    private boolean isTicket(HostDirectory.Entry entry) {
        return TicketId.ticketId(entry.name()).fold(cause -> skipped(entry.name(), cause.message()),
                                                    id -> true);
    }

    private boolean skipped(String name, String reason) {
        if (reported.add(name)) {
            log.accept("temper-agent skips tickets/" + name + ": " + reason);
        }

        return false;
    }

    @Override
    public Result<Unit> refresh() {
        index.restart();

        return tickets().mapToUnit();
    }

    @Override
    public Result<Option<String>> find(TicketId id, String file) {
        return HostState.find(files, dir + "/" + id.value() + "/" + file);
    }

    @Override
    public boolean settled(TicketId id) {
        return index.settled(id);
    }

    @Override
    public Option<String> settledHash(TicketId id) {
        return index.hash(id);
    }

    @Override
    public Option<Instant> acknowledgedAt(TicketId id) {
        return index.acknowledgedAt(id);
    }

    @Override
    public Unit settle(TicketId id, Option<String> hash, Option<Instant> born) {
        return index.settle(id, hash, born);
    }

    @Override
    public Option<Instant> born(TicketId id) {
        return index.born(id);
    }

    @Override
    public Unit created(TicketId id) {
        return index.created(id);
    }

    /// The creation that tells the listing of this poll about a directory it makes.
    public TicketCreation noting(TicketCreation creation) {
        return (id, file, text) -> creation.create(id, file, text)
                                           .map(done -> created(id));
    }
}
