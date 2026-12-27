package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.Admission;
import org.pragmatica.temper.v2.agent.book.Decision;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.entry.JobBook;
import org.pragmatica.temper.v2.agent.guard.GuardReading;
import org.pragmatica.temper.v2.agent.guard.Guards;
import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.temper.v2.agent.seam.DiskProbe;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.wire.WireName;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The production job book (IB1 step 1): the agent decides every offer by what the host says now, and the files and units are the
/// writer's (S2 WP8). An offer meets, in this order: the terms, the guards (an open ARC or reserve alarm is `H=0`, so every new
/// offer is refused `over-headroom`; a disk below the floor refuses a new offer `disk-low`), then AD3's rules (`b <= 0.75*MemTotal`,
/// `book + b <= H`). A refusal is listed under `refused[]` and writes nothing; an acceptance writes the record the rules resolved.
/// An id the book already holds is answered from the book whatever the disk says (G-h). An input that cannot be read decides
/// nothing: the offer is neither accepted nor refused, and the controller offers it again.
public record HostBook(HostFiles files,
                       TicketStore tickets,
                       AgentCgroup agentCgroup,
                       DiskProbe disk,
                       TermsSource terms,
                       BookWriter writer,
                       Refusals refusals,
                       Unknowns unknowns,
                       Overbooking overbooking,
                       Consumer<TicketAlarm> alarms,
                       ImageGate images) implements JobBook {
    public HostBook(HostFiles files,
                    TicketStore tickets,
                    AgentCgroup agentCgroup,
                    DiskProbe disk,
                    TermsSource terms,
                    BookWriter writer,
                    Refusals refusals,
                    Unknowns unknowns,
                    Overbooking overbooking,
                    Consumer<TicketAlarm> alarms,
                    ImageGate images) {
        this.files = files;
        this.tickets = tickets;
        this.agentCgroup = agentCgroup;
        this.disk = disk;
        this.terms = terms;
        this.writer = writer;
        this.refusals = refusals;
        this.unknowns = unknowns;
        this.overbooking = overbooking;
        this.alarms = alarms;
        this.images = images;
        Components.nonNull(this);
    }

    /// The book of a host that keeps the pinned images: an offer is refused while `images` is closed (C-T513 condition 3, `ImageGate`).
    public static HostBook hostBook(HostFiles files,
                                    TicketStore tickets,
                                    AgentCgroup agentCgroup,
                                    DiskProbe disk,
                                    TermsSource terms,
                                    BookWriter writer,
                                    Refusals refusals,
                                    Unknowns unknowns,
                                    Overbooking overbooking,
                                    Consumer<TicketAlarm> alarms,
                                    ImageGate images) {
        return new HostBook(files,
                            tickets,
                            agentCgroup,
                            disk,
                            terms,
                            writer,
                            refusals,
                            unknowns,
                            overbooking,
                            alarms,
                            images);
    }

    @Override
    public Unit overbook(Option<Integer> percent) {
        return overbooking.replace(percent);
    }

    @Override
    public Unit smallSlot(Option<Boolean> stated) {
        return overbooking.smallSlot(stated);
    }

    @Override
    public Unit memoryLimit(Option<Long> bytes) {
        return overbooking.limit(bytes);
    }

    @Override
    public Result<Unit> accept(Offer offer) {
        return terms.read()
                    .flatMap(read -> decided(offer, read));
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

    /// IB2: an id the answer states as running that has no entry in the book is the agent's `unknown[]`. A directory counts as an entry only while it holds an `accept.json`, a `grant.json`
    /// or a record: the directory a cancel leaves behind (`cancel.json`, #329) holds none, so the controller, which still holds the row RUNNING, is told and seals it.
    @Override
    public Result<Unit> reconcile(List<TicketId> running) {
        return tickets.tickets()
                      .flatMap(held -> lost(running, held))
                      .map(unknowns::replace);
    }

    private Result<List<TicketId>> lost(List<TicketId> running, List<TicketId> held) {
        return Result.allOf(running.stream().map(id -> entryless(id, held)).toList()).map(flags -> flagged(running,
                                                                                                           flags));
    }

    private static List<TicketId> flagged(List<TicketId> running, List<Boolean> flags) {
        return IntStream.range(0,
                               running.size())
                        .filter(flags::get)
                        .mapToObj(running::get)
                        .toList();
    }

    private Result<Boolean> entryless(TicketId id, List<TicketId> held) {
        return held.contains(id)
               ? Result.all(tickets.accept(id),
                            tickets.grant(id),
                            tickets.recorded(id))
                       .map((accept, grant, recorded) -> accept.isEmpty()
                                                         && grant.isEmpty()
                                                         && !recorded)
               : success(true);
    }

    private Result<Unit> decided(Offer offer, AgentTerms read) {
        return Result.all(Guards.read(files,
                                      disk,
                                      read.guard()).map(images::applied),
                          Admission.admission(files,
                                              tickets,
                                              agentCgroup,
                                              read.a())
                                   .map(admission -> admission.withOverbook(overbooking.percent(),
                                                                            overbooking.paced())
                                                              .withSmallSlot(overbooking.slotOn())))
                     .flatMap((guards, admission) -> admission.decide(offer,
                                                                      override(guards))
                                                              .flatMap(decision -> diskGated(offer, guards, decision))
                                                              .flatMap(decision -> recorded(offer, guards, decision)));
    }

    /// An open ARC or reserve alarm is `H=0`: the one way to say it to `Admission` is the controller's override, which only lowers.
    /// Without one it is the operator's memory limit.
    private Option<Long> override(GuardReading guards) {
        return guards.headroomZero()
               ? Option.some(0L)
               : overbooking.limit();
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

    private Result<Unit> recorded(Offer offer, GuardReading guards, Decision decision) {
        return switch (decision) {
            case Decision.Accepted accepted -> isolated("accept",
                                                        offer.id(),
                                                        listedRefused(offer.id(),
                                                                      writer.accept(accepted.record().withSpec(offer.spec()).withSource(offer.source()))).map(_ -> taken(accepted)),
                                                        unit());
            case Decision.Refused refused -> success(refusals.record(refused.listed(), why(guards, refused.why())));
        };
    }

    private Unit taken(Decision.Accepted accepted) {
        overbooking.accepted();

        return refusals.forget(accepted.record().id());
    }

    /// A refusal while the headroom is held at zero is the host's, whatever the size of the job: `over-headroom while closed [reserve-low]`; no name between the brackets is the image gate.
    private static String why(GuardReading guards, String reason) {
        return guards.headroomZero()
               ? reason + " while closed " + guards.alarms()
                                                   .stream()
                                                   .map(WireName::text)
                                                   .toList()
               : reason;
    }

    /// A step that fails for one ticket is that ticket's outcome and never the poll's (C-POLL-ISOLATE): the failure is the ticket's local
    /// alarm, and the step answers `fallback` so the poll goes on. The reads the book makes of the host as a whole (`terms`, the guards, the
    /// admission's view of the book, `tickets()`) are not steps of a ticket: they stay failures of the poll.
    private <T> Result<T> isolated(String step, TicketId id, Result<T> outcome, T fallback) {
        return outcome.onFailure(cause -> alarms.accept(TicketAlarm.ofTicket(step, id, cause)))
                      .fold(cause -> success(fallback),
                            Result::success);
    }

    /// An accept that fails also lists the id under `refused[]` as `agent-failed`: the controller returns an OFFERED row to WAITING on it and
    /// offers it again. A grant or a start has no such listing (the controller reads `refused[]` of an OFFERED row only; the row is RUNNING by
    /// then): its outcome is the alarm. MARKED GUESS, to be settled by the CTO.
    private <T> Result<T> listedRefused(TicketId id, Result<T> outcome) {
        return outcome.onFailure(cause -> refusals.record(PollBody.Refused.refused(id, RefusalReason.AGENT_FAILED.text())));
    }
}
