package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// The booking a ticket gets from the past runs of its shape (#576, the CTO's rule). The booking is also the job's hard memory
/// limit, so it never exceeds what was asked: `min(asked, max(2 GiB, 1.4 x the highest use of the last 20 runs))`.
public sealed interface LearnedBooking {
    long FLOOR = 2L<< 30;
    /// What a mutation run, or a build with a test filter and no ITs, books before its shape has any history.
    long UNPROVEN = 4L<< 30;
    int RUNS = 20;

    /// `exec` and `script` tickets always book what they ask; only these two kinds learn.
    static boolean learns(JobKind kind) {
        return kind == JobKind.BUILD || kind == JobKind.MUTATE;
    }

    /// A build whose selection is test classes only: it may run a part of what its next run does, so it starts small.
    static boolean filtered(Spec spec) {
        return ! spec.tests()
                     .isEmpty() && spec.its()
                                       .isEmpty();
    }

    /// The booking of a ticket of `kind` that asked for `asked`; `uses` are the uses of the runs of its shape, newest first, of
    /// which the first [#RUNS] count. The 1.4 is taken in integers and rounded up.
    static long booking(long asked, JobKind kind, boolean filtered, List<Long> uses) {
        if (!learns(kind)) {
            return asked;
        }

        var highest = uses.stream().limit(RUNS).mapToLong(Long::longValue).max();

        if (highest.isEmpty()) {
            return kind == JobKind.MUTATE || filtered
                   ? Math.min(asked, UNPROVEN)
                   : asked;
        }

        return Math.min(asked,
                        Math.max(FLOOR,
                                 Math.ceilDiv(highest.getAsLong() * 14, 10)));
    }

    /// The use a finished run leaves as evidence, none when it is no evidence (and then takes none of the [#RUNS] places):
    /// a run that is lost, cancelled or refused, or has neither a pinned peak nor an own kill. A run that hit its own limit
    /// (`FAILED(oom)`, or an own OOM kill) counts with the limit it ran under when that is higher, so the next booking rises.
    static Option<Long> use(Verdict verdict, Option<Long> pinned, Option<Long> ownKills, long limit) {
        if (Ticket.saysNothingAboutItsUse(verdict)) {
            return Option.none();
        }

        return hitOwnLimit(verdict, ownKills)
               ? Option.some(Math.max(pinned.or(0L), limit))
               : pinned;
    }

    static boolean hitOwnLimit(Verdict verdict, Option<Long> ownKills) {
        var failedOom = verdict instanceof Verdict.Failed failed && failed.kind() == FailureKind.OOM;

        return failedOom || ownKills.filter(kills -> kills > 0)
                                    .isPresent();
    }

    record unused() implements LearnedBooking {}
}
