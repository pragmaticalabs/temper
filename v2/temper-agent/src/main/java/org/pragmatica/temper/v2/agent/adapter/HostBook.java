package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;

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
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;

import static org.pragmatica.lang.Result.success;


/// The production job book (IB1 step 1): the agent decides every offer by what the host says now, and the files and units are the
/// writer's (S2 WP8). An offer meets, in this order: the terms, the guards (an open ARC or reserve alarm is `H=0`, so every new
/// offer is refused `over-headroom`; a disk below the floor refuses a new offer `disk-low`), then AD3's rules (`b <= 0.75*MemTotal`,
/// `book + b <= H`). A refusal is listed under `refused[]` and writes nothing; an acceptance writes the record the rules resolved.
/// An id the book already holds is answered from the book whatever the disk says (G-h). An input that cannot be read decides
/// nothing: the offer is neither accepted nor refused, and the controller offers it again.
public record HostBook(HostFiles files,
                       TicketStore tickets,
                       String agentCgroup,
                       DiskProbe disk,
                       TermsSource terms,
                       BookWriter writer,
                       Refusals refusals,
                       Unknowns unknowns) implements JobBook {
    public HostBook(HostFiles files,
                    TicketStore tickets,
                    String agentCgroup,
                    DiskProbe disk,
                    TermsSource terms,
                    BookWriter writer,
                    Refusals refusals,
                    Unknowns unknowns) {
        this.files = files;
        this.tickets = tickets;
        this.agentCgroup = agentCgroup;
        this.disk = disk;
        this.terms = terms;
        this.writer = writer;
        this.refusals = refusals;
        this.unknowns = unknowns;
        Components.nonNull(this);
    }

    public static HostBook hostBook(HostFiles files,
                                    TicketStore tickets,
                                    String agentCgroup,
                                    DiskProbe disk,
                                    TermsSource terms,
                                    BookWriter writer,
                                    Refusals refusals,
                                    Unknowns unknowns) {
        return new HostBook(files, tickets, agentCgroup, disk, terms, writer, refusals, unknowns);
    }

    @Override
    public Result<Unit> accept(Offer offer) {
        return terms.read()
                    .flatMap(read -> decided(offer, read))
                    .flatMap(decision -> recorded(offer, decision));
    }

    @Override
    public Result<Option<TicketId>> grant(TicketId id, long epoch, long answerSeq) {
        return writer.grant(id, epoch, answerSeq);
    }

    @Override
    public Result<Unit> start(TicketId id) {
        return writer.start(id);
    }

    @Override
    public Result<Unit> revoke(TicketId id) {
        return writer.revoke(id);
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
            case Decision.Accepted accepted -> writer.accept(accepted.record().withSpec(offer.spec())).map(done -> refusals.forget(accepted.record()
                                                                                                                                           .id()));
            case Decision.Refused refused -> success(refusals.record(refused.listed()));
        };
    }
}
