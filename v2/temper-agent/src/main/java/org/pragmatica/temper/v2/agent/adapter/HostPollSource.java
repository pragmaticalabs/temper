package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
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
import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.DiskProbe;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Accepted;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Sealed;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.wire.WireName;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The production poll source: the agent's state as the host and the book say it now. `H = Q - A - pinned_residue` (a negative `H`
/// reports as `0`; an open ARC or reserve alarm reports `H=0` whatever the figures say), `free = H - book`, the guards' two figures,
/// the three partitions and the terms hash. The drift guard is read at every poll (`DriftSource`, S-START): any difference from the terms
/// reports `H=0` and lists `partition-drift`, a foreign child of the queue slice lists `foreign-in-queue`, and a drift read that cannot
/// be made reports `H=0` and lists `partition-drift` too (the partitions cannot be shown to equal the terms). A guard alarm is raised to the sink at every poll it is open and listed in
/// `localAlarms`; a host input that cannot be read sends no poll (the next period tries again) and is never read as a quiet guard.
/// `slab-high` (`SlabWatch`) is listed beside them and leaves `H` as it is.
/// `kinds` names every job kind of this build (#550): a kind the controller must see announced is offered to no agent that did not name it.
/// `mirrors` names the repositories this host holds a usable mirror of (#565): the controller offers it a job of no other. A listing that cannot be read
/// names nothing and makes the capacity unknown (`h = 0`, `headroom-unknown` with the reason): no job is offered, and no submit is refused over a read error.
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
                             Overbooking overbooking,
                             Failures failures,
                             Restarts restarts,
                             DriftSource drift,
                             Consumer<Alarm> alarms,
                             ImageGate images,
                             HostMirrors mirrors) implements PollSource {
    public static final String AGENT_VERSION = "v2-s2wp9";
    private static final int DRIFT_TEXTS = 3;

    public HostPollSource(HostFiles files,
                          TicketStore tickets,
                          TicketBytes bytes,
                          AgentCgroup agentCgroup,
                          DiskProbe disk,
                          TermsSource terms,
                          Refusals refusals,
                          Unknowns unknowns,
                          Overbooking overbooking,
                          Failures failures,
                          Restarts restarts,
                          DriftSource drift,
                          Consumer<Alarm> alarms,
                          ImageGate images,
                          HostMirrors mirrors) {
        this.files = files;
        this.tickets = tickets;
        this.bytes = bytes;
        this.agentCgroup = agentCgroup;
        this.disk = disk;
        this.terms = terms;
        this.refusals = refusals;
        this.unknowns = unknowns;
        this.overbooking = overbooking;
        this.failures = failures;
        this.restarts = restarts;
        this.drift = drift;
        this.alarms = alarms;
        this.images = images;
        this.mirrors = mirrors;
        Components.nonNull(this);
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
                                                Overbooking overbooking,
                                                Failures failures,
                                                Restarts restarts,
                                                DriftSource drift,
                                                Consumer<Alarm> alarms,
                                                ImageGate images,
                                                HostMirrors mirrors) {
        return new HostPollSource(files,
                                  tickets,
                                  bytes,
                                  agentCgroup,
                                  disk,
                                  terms,
                                  refusals,
                                  unknowns,
                                  overbooking,
                                  failures,
                                  restarts,
                                  drift,
                                  alarms,
                                  images,
                                  mirrors);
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
                        .map(admission -> admission.withOverbook(overbooking.percent(),
                                                                 overbooking.paced())
                                                   .withSmallSlot(overbooking.slotOn()))
                        .flatMap(admission -> Result.all(JobBook.jobBook(tickets),
                                                         SealedHashes.sealedHashes(bytes),
                                                         retired())
                                                    .map((book, sealed, _) -> named(epoch,
                                                                                    read,
                                                                                    guards,
                                                                                    drifted,
                                                                                    Capacity.read(admission,
                                                                                                  Cgroups.cgroups(files)),
                                                                                    book,
                                                                                    sealed)));
    }

    private PollBody named(long epoch,
                           AgentTerms read,
                           GuardReading guards,
                           DriftReading drifted,
                           Capacity capacity,
                           JobBook book,
                           List<Sealed> sealed) {
        return mirrors.listing()
                      .fold(cause -> body(epoch,
                                          read,
                                          guards,
                                          drifted,
                                          Capacity.Unknown.unknown(cause),
                                          book,
                                          sealed,
                                          List.of()),
                            listed -> body(epoch,
                                           read,
                                           guards,
                                           drifted,
                                           capacity,
                                           book,
                                           sealed,
                                           listed.leftOut()).withMirrors(listed.names()));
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
                          List<Sealed> sealed,
                          List<String> leftOut) {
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
                                      SlabWatch.alarms(files),
                                      leftOut.stream().map(HostPollSource::oneLine).toList(),
                                      failures.listed())
                                  .flatMap(List::stream)
                                  .toList()).withKinds(List.of(JobKind.values()))
                                            .withSlotFree(slotFree(capacity, h));
    }

    private static long free(Capacity capacity, long h) {
        return switch (capacity) {
            case Capacity.Known known -> known.standing().free(h);
            case Capacity.Unknown _ -> 0;
        };
    }

    /// temper#624: reported only while the switch is on, and then 0 on a host whose capacity is unknown.
    private Option<Long> slotFree(Capacity capacity, long h) {
        return overbooking.slotOn()
               ? some(slotRoom(capacity, h))
               : none();
    }

    private static long slotRoom(Capacity capacity, long h) {
        return switch (capacity) {
            case Capacity.Known known -> known.standing().slotRoom(h);
            case Capacity.Unknown unknown -> 0;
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
                             Stream.concat(driftTexts(drifted.differences()),
                                           unreadAlarms(capacity)))
                     .toList();
    }

    /// What differs, each with the field, its value and the terms' value, beside `partition-drift`: a drift of one poll is otherwise gone before anybody can read the host.
    /// The controller refuses a poll of more than 64 alarms, so only the first `DRIFT_TEXTS` are listed and the rest counted (MARKED GUESS: 3); the journal has them all (`LoggedDrift`).
    private static Stream<String> driftTexts(List<String> differences) {
        var listed = differences.stream().limit(DRIFT_TEXTS).map(difference -> oneLine("drift: " + difference));

        return differences.size() > DRIFT_TEXTS
               ? Stream.concat(listed,
                               Stream.of("drift: " + (differences.size() - DRIFT_TEXTS) + " more in the agent's journal"))
               : listed;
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

    private long reportedH(GuardReading guards, DriftReading drifted, Capacity capacity) {
        return switch (capacity) {
            case Capacity.Known known -> guards.headroomZero() || drifted.headroomZero()
                                         ? 0
                                         : Math.max(0,
                                                    overbooking.limited(known.standing().h()));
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
