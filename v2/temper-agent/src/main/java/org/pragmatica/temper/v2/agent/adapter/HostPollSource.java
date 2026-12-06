package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.Admission;
import org.pragmatica.temper.v2.agent.book.BookEntry;
import org.pragmatica.temper.v2.agent.book.JobBook;
import org.pragmatica.temper.v2.agent.book.Standing;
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
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// The production poll source: the agent's state as the host and the book say it now. `H = Q - A - pinned_residue` (a negative `H`
/// reports as `0`; an open ARC or reserve alarm reports `H=0` whatever the figures say), `free = H - book`, the guards' two figures,
/// the three partitions and the terms hash. The drift guard is read at every poll (`DriftSource`, S-START): any difference from the terms
/// reports `H=0` and lists `partition-drift`, a foreign child of the queue slice lists `foreign-in-queue`, and a drift read that cannot
/// be made sends no poll. A guard alarm is raised to the sink at every poll it is open and listed in
/// `localAlarms`; a host input that cannot be read sends no poll (the next period tries again) and is never read as a quiet guard.
/// MARKED GUESS G5: `accepted[]` lists the book's entries that have an `accept.json`; `held[]`, `unknown[]` and `sealed[]` are
/// empty until S2 WP8 (the seal and its hash) lands.
public record HostPollSource(HostFiles files,
                             TicketStore tickets,
                             String agentCgroup,
                             DiskProbe disk,
                             TermsSource terms,
                             Refusals refusals,
                             DriftSource drift,
                             Consumer<Alarm> alarms) implements PollSource {
    public static final String AGENT_VERSION = "v2-s2wp9";

    public HostPollSource(HostFiles files,
                          TicketStore tickets,
                          String agentCgroup,
                          DiskProbe disk,
                          TermsSource terms,
                          Refusals refusals,
                          DriftSource drift,
                          Consumer<Alarm> alarms) {
        this.files = files;
        this.tickets = tickets;
        this.agentCgroup = agentCgroup;
        this.disk = disk;
        this.terms = terms;
        this.refusals = refusals;
        this.drift = drift;
        this.alarms = alarms;
        Components.nonNull(this);
    }

    public static HostPollSource hostPollSource(HostFiles files,
                                                TicketStore tickets,
                                                String agentCgroup,
                                                DiskProbe disk,
                                                TermsSource terms,
                                                Refusals refusals,
                                                DriftSource drift,
                                                Consumer<Alarm> alarms) {
        return new HostPollSource(files, tickets, agentCgroup, disk, terms, refusals, drift, alarms);
    }

    @Override
    public Result<PollBody> snapshot(long epoch) {
        return terms.read()
                    .flatMap(read -> Guards.read(files,
                                                 disk,
                                                 read.guard())
                                           .map(this::raised)
                                           .flatMap(guards -> withDrift(epoch, read, guards)));
    }

    private Result<PollBody> withDrift(long epoch, AgentTerms read, GuardReading guards) {
        return drift.read()
                    .flatMap(reading -> body(epoch, read, guards, reading));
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
                                                         Cgroups.cgroups(files).partitions())
                                                    .map((standing, book, partitions) -> body(epoch,
                                                                                              read,
                                                                                              guards,
                                                                                              drifted,
                                                                                              standing,
                                                                                              book,
                                                                                              partitions)));
    }

    private PollBody body(long epoch,
                          AgentTerms read,
                          GuardReading guards,
                          DriftReading drifted,
                          Standing standing,
                          JobBook book,
                          Partitions partitions) {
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
                            List.of(),
                            refusals.listed(),
                            List.of(),
                            List.of(),
                            alarmTexts(guards, drifted));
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
