package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.memory.Bound;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.temper.v2.agent.book.Refusal.EXCLUSIVE_NOT_ALONE;
import static org.pragmatica.temper.v2.agent.book.Refusal.NON_POSITIVE_BUDGET;
import static org.pragmatica.temper.v2.agent.book.Refusal.OVER_HEADROOM;
import static org.pragmatica.temper.v2.agent.book.Refusal.OVER_SCORE_BOUND;


/// AD3 (D760-763) and AD4's exclusive (D774), once the inputs are read: the offer is accepted only when
/// `b <= 0.75·MemTotal` and, with `h = min(H, H_ctl_override)`, `b <= min(h, free(h))` (`Headroom.free`: `h - book`, more on an overbooked
/// host, where one job still gets no more than `h`). `b` is the offer's budget, or for `--exclusive`
/// `min(H, 0.75·MemTotal)`, which the agent resolves here and the record states. The first rule that fails names the refusal.
/// An offer marked `slot` (temper#624) is measured against the small slot's room in place of `free(h)`, and is never exclusive.
/// The rules are pure; reading `MemTotal`, `H` and the book is `Admission`'s.
public sealed interface AdmissionRule {
    static Decision decide(Offer offer, Option<Long> hCtlOverride, long memTotal, Standing standing) {
        var h = bound(standing.h(), hCtlOverride);
        var budget = budget(offer, h, memTotal, standing);

        return offer.slot()
                    .or(false)
               ? inSlot(offer, h, memTotal, standing, budget)
               : ordinary(offer, h, memTotal, standing, budget);
    }

    private static Decision ordinary(Offer offer, long h, long memTotal, Standing standing, long budget) {
        return refusal(offer, h, memTotal, standing, budget).fold(() -> Decision.accepted(offer, budget),
                                                                  reason -> refused(offer, reason, standing, h, budget));
    }

    private static Decision inSlot(Offer offer, long h, long memTotal, Standing standing, long budget) {
        return offer.spec()
                    .exclusive()
               ? slotRefused(offer, OVER_HEADROOM, Bound.SLOT_EXCLUSIVE)
               : sized(offer, h, memTotal, standing, budget);
    }

    private static Decision sized(Offer offer, long h, long memTotal, Standing standing, long budget) {
        return refuse(budget <= 0, NON_POSITIVE_BUDGET).orElse(() -> refuse(budget > scoreBound(memTotal),
                                                                            OVER_SCORE_BOUND))
                     .map(reason -> Decision.refused(offer, reason))
                     .or(() -> roomFor(offer, h, standing, budget));
    }

    private static Decision roomFor(Offer offer, long h, Standing standing, long budget) {
        return budget > standing.slotRoom(h)
               ? slotRefused(offer, OVER_HEADROOM, standing.slotRefusing(h, budget))
               : Decision.accepted(offer, budget);
    }

    private static Decision slotRefused(Offer offer, Refusal reason, Bound bound) {
        return Decision.Refused.refused(offer, reason).withBound(some(bound));
    }

    /// `0.75·MemTotal`, rounded down: an integer `b` is at most `0.75·MemTotal` exactly when it is at most the floor.
    static long scoreBound(long memTotal) {
        return memTotal * 3 / 4;
    }

    /// D763: the override lowers the bound and never raises it.
    static long bound(long h, Option<Long> hCtlOverride) {
        return hCtlOverride.map(override -> Math.min(h, override))
                           .or(h);
    }

    private static Decision refused(Offer offer, Refusal reason, Standing standing, long h, long budget) {
        return Decision.Refused.refused(offer, reason).withBound(standing.overbook()
                                                                         .filter(_ -> reason == OVER_HEADROOM)
                                                                         .map(over -> over.refusing(h,
                                                                                                    standing.book(),
                                                                                                    budget)));
    }

    /// A job that runs alone books all a host may book: under a memory limit that is the limit. A closed host (`h` is 0) sizes it by its own
    /// `H`, so the refusal says there is no headroom.
    private static long budget(Offer offer, long h, long memTotal, Standing standing) {
        return offer.spec()
                    .exclusive()
               ? Math.min(h > 0
                          ? h
                          : standing.h(),
                          scoreBound(memTotal))
               : offer.budget();
    }

    private static Option<Refusal> refusal(Offer offer, long h, long memTotal, Standing standing, long budget) {
        return refuse(offer.spec().exclusive() && standing.book() + standing.slotted() > 0,
                      EXCLUSIVE_NOT_ALONE).orElse(() -> refuse(budget <= 0, NON_POSITIVE_BUDGET))
                     .orElse(() -> refuse(budget > scoreBound(memTotal),
                                          OVER_SCORE_BOUND))
                     .orElse(() -> refuse(budget > Math.min(h,
                                                            standing.free(h)),
                                          OVER_HEADROOM));
    }

    private static Option<Refusal> refuse(boolean failed, Refusal reason) {
        return failed
               ? some(reason)
               : none();
    }

    record unused() implements AdmissionRule {}
}
