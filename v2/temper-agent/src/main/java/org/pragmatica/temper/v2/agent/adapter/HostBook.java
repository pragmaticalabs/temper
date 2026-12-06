package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.function.Consumer;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.Admission;
import org.pragmatica.temper.v2.agent.book.Decision;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.entry.JobBook;
import org.pragmatica.temper.v2.agent.guard.GuardReading;
import org.pragmatica.temper.v2.agent.guard.Guards;
import org.pragmatica.temper.v2.agent.seam.DiskProbe;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.source.SourceError;
import org.pragmatica.temper.v2.agent.source.SourcePreparation;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The production job book (IB1 step 1): the agent decides every offer by what the host says now, and the files and units are the
/// writer's (S2 WP8). An offer meets, in this order: the terms, the guards (an open ARC or reserve alarm is `H=0`, so every new
/// offer is refused `over-headroom`; a disk below the floor refuses a new offer `disk-low`), then AD3's rules (`b <= 0.75*MemTotal`,
/// `book + b <= H`). A refusal is listed under `refused[]` and writes nothing; an acceptance writes the record the rules resolved.
/// An id the book already holds is answered from the book whatever the disk says (G-h). An input that cannot be read decides
/// nothing: the offer is neither accepted nor refused, and the controller offers it again. An accepted offer's workspace is made before its
/// `accept.json` is written (`SourcePreparation`): a source that cannot be prepared refuses the offer under the reason of its `SourceError`.
public record HostBook(HostFiles files,
                       TicketStore tickets,
                       String agentCgroup,
                       DiskProbe disk,
                       TermsSource terms,
                       BookWriter writer,
                       Refusals refusals,
                       Unknowns unknowns,
                       SourcePreparation sources,
                       Consumer<TicketAlarm> alarms) implements JobBook {
    public HostBook(HostFiles files,
                    TicketStore tickets,
                    String agentCgroup,
                    DiskProbe disk,
                    TermsSource terms,
                    BookWriter writer,
                    Refusals refusals,
                    Unknowns unknowns,
                    SourcePreparation sources,
                    Consumer<TicketAlarm> alarms) {
        this.files = files;
        this.tickets = tickets;
        this.agentCgroup = agentCgroup;
        this.disk = disk;
        this.terms = terms;
        this.writer = writer;
        this.refusals = refusals;
        this.unknowns = unknowns;
        this.sources = sources;
        this.alarms = alarms;
        Components.nonNull(this);
    }

    public static HostBook hostBook(HostFiles files,
                                    TicketStore tickets,
                                    String agentCgroup,
                                    DiskProbe disk,
                                    TermsSource terms,
                                    BookWriter writer,
                                    Refusals refusals,
                                    Unknowns unknowns,
                                    SourcePreparation sources,
                                    Consumer<TicketAlarm> alarms) {
        return new HostBook(files, tickets, agentCgroup, disk, terms, writer, refusals, unknowns, sources, alarms);
    }

    @Override
    public Result<Unit> accept(Offer offer) {
        return terms.read()
                    .flatMap(read -> decided(offer, read))
                    .flatMap(decision -> recorded(offer, decision));
    }

    @Override
    public Result<Option<TicketId>> grant(TicketId id, long epoch, long answerSeq) {
        return isolated("grant", id, writer.grant(id, epoch, answerSeq), Option.none());
    }

    @Override
    public Result<Unit> start(TicketId id) {
        return isolated("start", id, writer.start(id), unit());
    }

    @Override
    public Result<Unit> revoke(TicketId id) {
        return isolated("revoke", id, writer.revoke(id), unit());
    }

    @Override
    public Result<Unit> discardOlderThan(long epoch) {
        return writer.discardOlderThan(epoch);
    }

    @Override
    public Result<Unit> retire() {
        return writer.retire();
    }

    @Override
    public Result<Unit> sealEnded(long epoch) {
        return writer.sealEnded(epoch);
    }

    @Override
    public Result<Unit> reconcile(List<TicketId> running) {
        return tickets.tickets()
                      .map(held -> unknowns.replace(lost(running, held)));
    }

    private static List<TicketId> lost(List<TicketId> running, List<TicketId> held) {
        return running.stream()
                      .filter(id -> !held.contains(id))
                      .toList();
    }

    private Result<Decision> decided(Offer offer, AgentTerms read) {
        return Result.all(Guards.read(files,
                                      disk,
                                      read.guard()),
                          Admission.admission(files,
                                              tickets,
                                              agentCgroup,
                                              read.a()))
                     .flatMap((guards, admission) -> admission.decide(offer,
                                                                      override(guards))
                                                              .flatMap(decision -> diskGated(offer, guards, decision)));
    }

    /// An open ARC or reserve alarm is `H=0`: the one way to say it to `Admission` is the controller's override, which only lowers.
    private static Option<Long> override(GuardReading guards) {
        return guards.headroomZero()
               ? Option.some(0L)
               : Option.none();
    }

    private Result<Decision> diskGated(Offer offer, GuardReading guards, Decision decision) {
        return switch (decision) {
            case Decision.Accepted _ when guards.refusesOffers() -> tickets.accept(offer.id()).map(held -> held.isPresent()
                                                                                                           ? decision
                                                                                                           : Decision.Refused.refused(offer,
                                                                                                                                      RefusalReason.DISK_LOW));
            default -> success(decision);
        };
    }

    private Result<Unit> recorded(Offer offer, Decision decision) {
        return switch (decision) {
            case Decision.Accepted accepted -> isolated("accept",
                                                        offer.id(),
                                                        listedRefused(offer.id(),
                                                                      sources.prepared(offer).flatMap(prepared -> writer.accept(accepted.record()
                                                                                                                                        .withSpec(offer.spec())))).map(done -> refusals.forget(accepted.record()
                                                                                                                                                                                                       .id())),
                                                        unit());
            case Decision.Refused refused -> success(refusals.record(refused.listed()));
        };
    }

    /// A step that fails for one ticket is that ticket's outcome and never the poll's (C-POLL-ISOLATE): the failure is the ticket's local
    /// alarm, and the step answers `fallback` so the poll goes on. The reads the book makes of the host as a whole (`terms`, the guards, the
    /// admission's view of the book, `tickets()`) are not steps of a ticket: they stay failures of the poll.
    private <T> Result<T> isolated(String step, TicketId id, Result<T> outcome, T fallback) {
        return outcome.onFailure(cause -> alarms.accept(TicketAlarm.ofTicket(step, id, cause)))
                      .fold(cause -> success(fallback),
                            Result::success);
    }

    /// An accept that fails also lists the id under `refused[]`: the controller returns an OFFERED row to WAITING on it and offers it again. The
    /// reason is the one place that names it: a source that cannot be prepared (`SourceError`, made before the accept is written, so no job
    /// starts without a verified workspace) is listed under its own spelling, anything else is `agent-failed`. A grant or a start has no such
    /// listing (the controller reads `refused[]` of an OFFERED row only; the row is RUNNING by then): its outcome is the alarm. MARKED GUESS, to
    /// be settled by the CTO.
    private <T> Result<T> listedRefused(TicketId id, Result<T> outcome) {
        return outcome.onFailure(cause -> refusals.record(PollBody.Refused.refused(id, reasonOf(cause))));
    }

    private static String reasonOf(Cause cause) {
        return cause instanceof SourceError source
               ? source.reason()
               : RefusalReason.AGENT_FAILED.text();
    }
}
