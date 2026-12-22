package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.Admission;
import org.pragmatica.temper.v2.agent.book.BookEntry;
import org.pragmatica.temper.v2.agent.book.Capacity;
import org.pragmatica.temper.v2.agent.book.JobBook;
import org.pragmatica.temper.v2.agent.book.TicketBytes;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.drift.DriftReading;
import org.pragmatica.temper.v2.agent.entry.PollSource;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.guard.GuardReading;
import org.pragmatica.temper.v2.agent.guard.Guards;
import org.pragmatica.temper.v2.agent.guard.ImageGate;
import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.memory.Headroom;
import org.pragmatica.temper.v2.agent.seam.DiskProbe;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Accepted;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Sealed;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.wire.WireName;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The production poll source: the agent's state as the host and the book say it now. `H = Q - A - pinned_residue` (a negative `H`
/// reports as `0`; an open ARC or reserve alarm reports `H=0` whatever the figures say), `free = H - book`, the guards' two figures,
/// the three partitions and the terms hash. The drift guard is read at every poll (`DriftSource`, S-START): any difference from the terms
/// reports `H=0` and lists `partition-drift`, a foreign child of the queue slice lists `foreign-in-queue`, and a drift read that cannot
/// be made reports `H=0` and lists `partition-drift` too (the partitions cannot be shown to equal the terms). A guard alarm is raised to the sink at every poll it is open and listed in
/// `localAlarms`; a host input that cannot be read sends no poll (the next period tries again) and is never read as a quiet guard.
/// MARKED GUESS G5: `accepted[]` lists the book's entries that have an `accept.json`; `held[]` lists the entries held under a grant (the
/// controller states each, IB1 step 3, and alarms `revoked-held` for one it revoked); `unknown[]` is `Unknowns`' (the last answer's running
/// ids that have no directory, IB2); `sealed[]` is `SealedHashes`' (each durable record with the hash of its bytes, D1005).
public record HostPollSource(HostFiles files,
                             TicketStore tickets,
                             TicketBytes bytes,
                             AgentCgroup agentCgroup,
                             DiskProbe disk,
                             TermsSource terms,
                             Refusals refusals,
                             Unknowns unknowns,
                             Failures failures,
                             Restarts restarts,
                             DriftSource drift,
                             Consumer<Alarm> alarms,
                             ImageGate images) implements PollSource {
    public static final String AGENT_VERSION = "v2-s2wp9";

    public HostPollSource(HostFiles files,
                          TicketStore tickets,
                          TicketBytes bytes,
                          AgentCgroup agentCgroup,
                          DiskProbe disk,
                          TermsSource terms,
                          Refusals refusals,
                          Unknowns unknowns,
                          Failures failures,
                          Restarts restarts,
                          DriftSource drift,
                          Consumer<Alarm> alarms,
                          ImageGate images) {
        this.files = files;
        this.tickets = tickets;
        this.bytes = bytes;
        this.agentCgroup = agentCgroup;
        this.disk = disk;
        this.terms = terms;
        this.refusals = refusals;
        this.unknowns = unknowns;
        this.failures = failures;
        this.restarts = restarts;
        this.drift = drift;
        this.alarms = alarms;
        this.images = images;
        Components.nonNull(this);
    }

    public static HostPollSource hostPollSource(HostFiles files,
                                                TicketStore tickets,
                                                TicketBytes bytes,
                                                AgentCgroup agentCgroup,
                                                DiskProbe disk,
                                                TermsSource terms,
                                                Refusals refusals,
                                                Unknowns unknowns,
                                                Failures failures,
                                                Restarts restarts,
                                                DriftSource drift,
                                                Consumer<Alarm> alarms) {
        return hostPollSource(files,
                              tickets,
                              bytes,
                              agentCgroup,
                              disk,
                              terms,
                              refusals,
                              unknowns,
                              failures,
                              restarts,
                              drift,
                              alarms,
                              ImageGate.unguarded());
    }

    /// The source of a host that keeps the pinned images: `H=0` is reported while `images` is closed (C-T513 condition 3, `ImageGate`).
    public static HostPollSource hostPollSource(HostFiles files,
                                                TicketStore tickets,
                                                TicketBytes bytes,
                                                AgentCgroup agentCgroup,
                                                DiskProbe disk,
                                                TermsSource terms,
                                                Refusals refusals,
                                                Unknowns unknowns,
                                                Failures failures,
                                                Restarts restarts,
                                                DriftSource drift,
                                                Consumer<Alarm> alarms,
                                                ImageGate images) {
        return new HostPollSource(files,
                                  tickets,
                                  bytes,
                                  agentCgroup,
                                  disk,
                                  terms,
                                  refusals,
                                  unknowns,
                                  failures,
                                  restarts,
                                  drift,
                                  alarms,
                                  images);
    }

    @Override
    public Result<PollBody> snapshot(long epoch) {
        return bytes.refresh()
                    .flatMap(listed -> terms.read())
                    .flatMap(read -> Guards.read(files,
                                                 disk,
                                                 read.guard())
                                           .map(images::applied)
                                           .map(this::raised)
                                           .flatMap(guards -> withDrift(epoch, read, guards)));
    }

    private Result<PollBody> withDrift(long epoch, AgentTerms read, GuardReading guards) {
        return drift.read()
                    .recover(HostPollSource::unreadable)
                    .flatMap(reading -> body(epoch, read, guards, reading));
    }

    /// FER (degrade forward) at the drift read: a read that fails offers `H=0` with `partition-drift` instead of sending no poll. The
    /// guarantee: while the partitions cannot be read the host offers nothing, and the last good value is never reused (nothing is kept
    /// between polls). The next poll reads again, so a read that works again offers again; `HostPollSourceReportsTheHostTest` and
    /// `DriftIsReadAtEveryPollTest` pin it. MARKED GUESS: the alarm is `partition-drift`, no alarm of its own.
    private static DriftReading unreadable(Cause cause) {
        return DriftReading.driftReading(List.of("drift read failed: " + cause.message()),
                                         List.of());
    }

    private GuardReading raised(GuardReading guards) {
        guards.alarms().forEach(alarms);

        return guards;
    }

    private Result<PollBody> body(long epoch, AgentTerms read, GuardReading guards, DriftReading drifted) {
        return Admission.admission(files,
                                   tickets,
                                   agentCgroup,
                                   read.a())
                        .flatMap(admission -> Result.all(JobBook.jobBook(tickets),
                                                         SealedHashes.sealedHashes(bytes),
                                                         retired())
                                                    .map((book, sealed, _) -> body(epoch,
                                                                                   read,
                                                                                   guards,
                                                                                   drifted,
                                                                                   Capacity.read(admission,
                                                                                                 Cgroups.cgroups(files)),
                                                                                   book,
                                                                                   sealed)));
    }

    /// #505: the local alarms of a ticket whose directory is gone leave the list before it is read (the ticket was collected). A listing that fails retires nothing: the sweep raises its own alarm for it.
    private Result<Unit> retired() {
        return tickets.tickets()
                      .fold(cause -> success(unit()),
                            ids -> success(failures.retireAbsent(ids.stream()
                                                                    .map(TicketId::value)
                                                                    .collect(Collectors.toSet()))));
    }

    /// Capacity that cannot be read still sends the poll (liveness is not capacity): `h = 0`, `free = 0`, no residue and empty partitions, and the
    /// alarm `headroom-unknown` with the failure's text. The controller lists the host and places nothing on it; the next poll reads again.
    private PollBody body(long epoch,
                          AgentTerms read,
                          GuardReading guards,
                          DriftReading drifted,
                          Capacity capacity,
                          JobBook book,
                          List<Sealed> sealed) {
        var h = reportedH(guards, drifted, capacity);

        return new PollBody(epoch,
                            AGENT_VERSION,
                            read.sha256(),
                            h,
                            free(capacity, h),
                            residue(capacity),
                            guards.diskFree(),
                            guards.reserveUsed(),
                            partitions(capacity),
                            accepted(book),
                            held(book),
                            refusals.listed(),
                            unknowns.listed(),
                            sealed,
                            Stream.of(alarmTexts(guards, drifted, capacity),
                                      restarts.alarms(),
                                      failures.listed())
                                  .flatMap(List::stream)
                                  .toList());
    }

    private static long free(Capacity capacity, long h) {
        return switch (capacity) {
            case Capacity.Known known -> Headroom.free(h,
                                                       known.standing().book());
            case Capacity.Unknown _ -> 0;
        };
    }

    private static long residue(Capacity capacity) {
        return switch (capacity) {
            case Capacity.Known known -> known.standing().residue();
            case Capacity.Unknown _ -> 0;
        };
    }

    private static Partitions partitions(Capacity capacity) {
        return switch (capacity) {
            case Capacity.Known known -> known.partitions();
            case Capacity.Unknown _ -> Partitions.partitions(0, 0, 0);
        };
    }

    private static List<String> alarmTexts(GuardReading guards, DriftReading drifted, Capacity capacity) {
        return Stream.concat(Stream.<WireName> concat(guards.alarms().stream(),
                                                      drifted.alarms().stream())
                                   .map(WireName::text),
                             unreadAlarms(capacity))
                     .toList();
    }

    private static Stream<String> unreadAlarms(Capacity capacity) {
        return switch (capacity) {
            case Capacity.Known _ -> Stream.empty();
            case Capacity.Unknown unknown -> Stream.of(Alarm.HEADROOM_UNKNOWN.text(),
                                                       oneLine("headroom read failed: " + unknown.cause().message()));
        };
    }

    /// One journal line, at most `Failures.WIDTH` characters: the controller writes an alarm name to its journal as it is.
    static String oneLine(String text) {
        var flat = text.replace('\n', ' ').replace('\r', ' ');

        return flat.length() <= Failures.WIDTH
               ? flat
               : String.valueOf(flat.toCharArray(), 0, Failures.WIDTH);
    }

    private static long reportedH(GuardReading guards, DriftReading drifted, Capacity capacity) {
        return switch (capacity) {
            case Capacity.Known known -> guards.headroomZero() || drifted.headroomZero()
                                         ? 0
                                         : Math.max(0,
                                                    known.standing().h());
            case Capacity.Unknown _ -> 0;
        };
    }

    private static List<TicketId> held(JobBook book) {
        return book.entries()
                   .stream()
                   .filter(BookEntry::running)
                   .map(BookEntry::id)
                   .toList();
    }

    private static List<Accepted> accepted(JobBook book) {
        return book.entries()
                   .stream()
                   .flatMap(HostPollSource::listed)
                   .toList();
    }

    private static Stream<Accepted> listed(BookEntry entry) {
        return entry.seq()
                    .map(seq -> Accepted.accepted(entry.id(),
                                                  seq))
                    .stream();
    }
}
