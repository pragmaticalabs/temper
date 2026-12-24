package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Option;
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
/// The rules are pure; reading `MemTotal`, `H` and the book is `Admission`'s.
public sealed interface AdmissionRule {
    static Decision decide(Offer offer, Option<Long> hCtlOverride, long memTotal, Standing standing) {
        var budget = budget(offer, memTotal, standing);

        var h = bound(standing.h(), hCtlOverride);

        return refusal(offer, h, memTotal, standing, budget).fold(() -> Decision.accepted(offer, budget),
                                                                  reason -> refused(offer, reason, standing, h, budget));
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

    private static long budget(Offer offer, long memTotal, Standing standing) {
        return offer.spec()
                    .exclusive()
               ? Math.min(standing.h(), scoreBound(memTotal))
               : offer.budget();
    }

    private static Option<Refusal> refusal(Offer offer,
                                           long h,
                                           long memTotal,
                                           Standing standing,
                                           long budget) {
        return refuse(offer.spec().exclusive() && standing.book() > 0,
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
