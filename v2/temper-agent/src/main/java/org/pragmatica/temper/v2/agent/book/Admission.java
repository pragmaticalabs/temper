package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.memory.Headroom;
import org.pragmatica.temper.v2.agent.memory.MemInfo;
import org.pragmatica.temper.v2.agent.memory.Overbook;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.pragmatica.lang.Result.success;


/// AD3: the agent is the authority on admission to its own host. It reads `H`, the book and `MemTotal` at each decision and applies
/// `AdmissionRule`; an offer for an id already in the book is answered from the book, not admitted again (G-h). `agentCgroup` is the agent unit's cgroup (D711) and `agentTerm` is `A`, a term and not a host reading.
public record Admission(HostFiles files,
                        Cgroups cgroups,
                        TicketStore tickets,
                        AgentCgroup agentCgroup,
                        long agentTerm,
                        Option<Integer> overbookPercent,
                        boolean paced,
                        boolean smallSlot) {
    /// D_max: the longest run deadline the agent accepts, so a unit is stopped (`RuntimeMaxSec`) before the collection could reach its ticket: `GcPlan.TICKET_LIFE` (L_gc, 7 days) exceeds `Ticket.OFFER_LIFETIME` (15 s, controller) + D_max + `GcPlan.RUN_MARGIN` (2 days), pinned by `TicketLifeCoversTheOfferAndTheRunTest` (e2e-tests; `GcLimitsTest` pins D_max + RUN_MARGIN alone).
    /// [guess: 24 hours, the longest legitimate v1 run; no v1 duration figure is recorded in cutover-metrics.md; settle: CTO from the v1 queue]
    public static final int DEADLINE_MAX_SECONDS = Spec.RUN_DEADLINE_MAX_SECONDS;
    private static final String MEM_TOTAL = "MemTotal";

    private static final Cause NEGATIVE_TERM = Causes.cause("The agent term A is a byte count and cannot be negative");

    public Admission(HostFiles files,
                     Cgroups cgroups,
                     TicketStore tickets,
                     AgentCgroup agentCgroup,
                     long agentTerm,
                     Option<Integer> overbookPercent,
                     boolean paced,
                     boolean smallSlot) {
        this.files = files;
        this.cgroups = cgroups;
        this.tickets = tickets;
        this.agentCgroup = agentCgroup;
        this.agentTerm = agentTerm;
        this.overbookPercent = overbookPercent;
        this.paced = paced;
        this.smallSlot = smallSlot;
        Components.nonNull(this);
    }

    public static Result<Admission> admission(HostFiles files,
                                              TicketStore tickets,
                                              AgentCgroup agentCgroup,
                                              long agentTerm) {
        return Verify.ensure(agentTerm, Verify.Is::nonNegative, NEGATIVE_TERM).map(term -> new Admission(files,
                                                                                                         Cgroups.cgroups(files),
                                                                                                         tickets,
                                                                                                         agentCgroup,
                                                                                                         term,
                                                                                                         Option.none(),
                                                                                                         false,
                                                                                                         false));
    }

    /// This admission on a host whose last answer stated how far its bookings may pass `H` (`Overbook`); none: they end at `H`.
    /// `justAccepted`: it took a job a moment ago.
    public Admission withOverbook(Option<Integer> percent, boolean justAccepted) {
        return new Admission(files, cgroups, tickets, agentCgroup, agentTerm, percent, justAccepted, smallSlot);
    }

    /// This admission on a host whose last answer switched the small slot on or off (temper#624). Its pace is `withOverbook`'s `justAccepted`.
    public Admission withSmallSlot(boolean on) {
        return new Admission(files, cgroups, tickets, agentCgroup, agentTerm, overbookPercent, paced, on);
    }

    /// D761-762: `H = Q - A - pinned_residue` and the book, read now. `Standing.free` is what a poll reports.
    public Result<Standing> standing() {
        return JobBook.jobBook(tickets).flatMap(this::standingOf);
    }

    /// AD3: accepts or refuses one offer. A refusal is a `Decision`; a failure means an input could not be read, and the caller
    /// accepts nothing (C-S2-HOSTREAD). An offer the agent cannot run at all is refused before any input is read: one whose Spec
    /// asks for `--net isolated` (builds run with `--net host` until AD7 lands: fail closed, WP11) and one whose Spec has no run
    /// deadline (C-S11-DEADLINE: every unit starts bounded) or one above [#DEADLINE_MAX_SECONDS] (C-V2-GC-LIMITS (c): a unit that can still run is never collected).
    public Result<Decision> decide(Offer offer, Option<Long> hCtlOverride) {
        return unrunnable(offer).map(reason -> success(Decision.refused(offer, reason)))
                         .or(() -> read(offer, hCtlOverride));
    }

    private Result<Decision> read(Offer offer, Option<Long> hCtlOverride) {
        return Result.all(memTotal(),
                          JobBook.jobBook(tickets))
                     .flatMap((total, book) -> decided(offer, hCtlOverride, total, book));
    }

    private static Option<Refusal> unrunnable(Offer offer) {
        return offer.spec()
                    .net() == NetMode.ISOLATED
               ? Option.some(Refusal.NET_ISOLATED_UNSUPPORTED)
               : withoutDeadline(offer);
    }

    private static Option<Refusal> withoutDeadline(Offer offer) {
        var deadline = offer.spec().runDeadlineSeconds();

        return deadline.isEmpty()
               ? Option.some(Refusal.NO_RUN_DEADLINE)
               : deadline.filter(seconds -> seconds > DEADLINE_MAX_SECONDS)
                         .map(_ -> Refusal.RUN_DEADLINE_OVER_MAX);
    }

    /// G-h: an id already in the book is not admitted again (`Decision.reoffered`); any other offer meets the rules.
    private Result<Decision> decided(Offer offer, Option<Long> hCtlOverride, long total, JobBook book) {
        return book.find(offer.id())
                   .map(held -> Decision.reoffered(offer, held))
                   .map(Result::success)
                   .or(() -> admitted(offer, hCtlOverride, total, book));
    }

    private Result<Decision> admitted(Offer offer, Option<Long> hCtlOverride, long total, JobBook book) {
        return standingOf(book).map(standing -> AdmissionRule.decide(offer, hCtlOverride, total, standing));
    }

    private Result<Standing> standingOf(JobBook book) {
        return Result.all(cgroups.memoryMax(Cgroups.QUEUE),
                          cgroups.residue(Cgroups.QUEUE,
                                          agentCgroup.unit(),
                                          book.jobCgroups(agentCgroup)),
                          reading(book))
                     .map((queue, residue, reading) -> Standing.standing(Headroom.h(queue, agentTerm, residue),
                                                                         residue,
                                                                         book.ordinary())
                                                               .withOverbook(reading.filter(_ -> overbookPercent.isPresent()))
                                                               .withSlot(book.slotted(),
                                                                         reading.filter(_ -> smallSlot)));
    }

    /// The host's figures, read once and only when a percent or the small slot needs them. The slot alone has no percent: the reading then
    /// carries the neutral one, which neither `slotRoom` nor `slotRefusing` uses.
    private Result<Option<Overbook>> reading(JobBook book) {
        return overbookPercent.isPresent() || smallSlot
               ? read(book, overbookPercent.or(AnswerBody.MIN_OVERBOOK)).map(Option::some)
               : success(Option.none());
    }

    private Result<Overbook> read(JobBook book, int percent) {
        return book.unstarted(tickets)
                   .map(unstarted -> Overbook.read(files,
                                                   percent,
                                                   unstarted,
                                                   Runtime.getRuntime().availableProcessors(),
                                                   paced));
    }

    private Result<Long> memTotal() {
        return MemInfo.memInfo(files).flatMap(info -> info.field(MEM_TOTAL));
    }
}
