package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.Admission;
import org.pragmatica.temper.v2.agent.book.BookEntry;
import org.pragmatica.temper.v2.agent.book.JobBook;
import org.pragmatica.temper.v2.agent.book.Standing;
import org.pragmatica.temper.v2.agent.book.TicketBytes;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.drift.DriftReading;
import org.pragmatica.temper.v2.agent.entry.PollSource;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.guard.GuardReading;
import org.pragmatica.temper.v2.agent.guard.Guards;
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
                             String agentCgroup,
                             DiskProbe disk,
                             TermsSource terms,
                             Refusals refusals,
                             Unknowns unknowns,
                             Failures failures,
                             DriftSource drift,
                             Consumer<Alarm> alarms) implements PollSource {
    public static final String AGENT_VERSION = "v2-s2wp9";

    public HostPollSource(HostFiles files,
                          TicketStore tickets,
                          TicketBytes bytes,
                          String agentCgroup,
                          DiskProbe disk,
                          TermsSource terms,
                          Refusals refusals,
                          Unknowns unknowns,
                          Failures failures,
                          DriftSource drift,
                          Consumer<Alarm> alarms) {
        this.files = files;
        this.tickets = tickets;
        this.bytes = bytes;
        this.agentCgroup = agentCgroup;
        this.disk = disk;
        this.terms = terms;
        this.refusals = refusals;
        this.unknowns = unknowns;
        this.failures = failures;
        this.drift = drift;
        this.alarms = alarms;
        Components.nonNull(this);
    }

    public static HostPollSource hostPollSource(HostFiles files,
                                                TicketStore tickets,
                                                TicketBytes bytes,
                                                String agentCgroup,
                                                DiskProbe disk,
                                                TermsSource terms,
                                                Refusals refusals,
                                                Unknowns unknowns,
                                                Failures failures,
                                                DriftSource drift,
                                                Consumer<Alarm> alarms) {
        return new HostPollSource(files,
                                  tickets,
                                  bytes,
                                  agentCgroup,
                                  disk,
                                  terms,
                                  refusals,
                                  unknowns,
                                  failures,
                                  drift,
                                  alarms);
    }

    @Override
    public Result<PollBody> snapshot(long epoch) {
        return bytes.refresh()
                    .flatMap(listed -> terms.read())
                    .flatMap(read -> Guards.read(files,
                                                 disk,
                                                 read.guard())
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
                        .flatMap(admission -> Result.all(admission.standing(),
                                                         JobBook.jobBook(tickets),
                                                         Cgroups.cgroups(files).partitions(),
                                                         SealedHashes.sealedHashes(bytes))
                                                    .map((standing, book, partitions, sealed) -> body(epoch,
                                                                                                      read,
                                                                                                      guards,
                                                                                                      drifted,
                                                                                                      standing,
                                                                                                      book,
                                                                                                      partitions,
                                                                                                      sealed)));
    }

    private PollBody body(long epoch,
                          AgentTerms read,
                          GuardReading guards,
                          DriftReading drifted,
                          Standing standing,
                          JobBook book,
                          Partitions partitions,
                          List<Sealed> sealed) {
        var h = reportedH(guards, drifted, standing);

        return new PollBody(epoch,
                            AGENT_VERSION,
                            read.sha256(),
                            h,
                            Headroom.free(h, standing.book()),
                            standing.residue(),
                            guards.diskFree(),
                            guards.reserveUsed(),
                            partitions,
                            accepted(book),
                            held(book),
                            refusals.listed(),
                            unknowns.listed(),
                            sealed,
                            Stream.concat(alarmTexts(guards, drifted).stream(),
                                          failures.listed().stream()).toList());
    }

    private static List<String> alarmTexts(GuardReading guards, DriftReading drifted) {
        return Stream.<WireName> concat(guards.alarms().stream(),
                                        drifted.alarms().stream())
                     .map(WireName::text)
                     .toList();
    }

    private static long reportedH(GuardReading guards, DriftReading drifted, Standing standing) {
        return guards.headroomZero() || drifted.headroomZero()
               ? 0
               : Math.max(0, standing.h());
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
