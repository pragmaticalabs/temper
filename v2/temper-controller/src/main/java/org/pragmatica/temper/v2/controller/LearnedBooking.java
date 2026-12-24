package org.pragmatica.temper.v2.controller;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutateStatus;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// The booking a ticket gets from the past runs of its shape (#576, the CTO's rule). The booking is also the job's hard memory
/// limit, so it never exceeds what was asked: `min(asked, max(2 GiB, 1.4 x the highest use of the last 20 completed runs))`.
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

    /// The highest uses the past runs of a shape leave: of the last [#RUNS] completed ones, and of the incomplete ones that ended since the oldest of those.
    record Past(Option<Long> completed, Option<Long> incomplete) {
        public static Past past(Option<Long> completed, Option<Long> incomplete) {
            return new Past(completed, incomplete);
        }
    }

    /// The booking of a ticket of `kind` that asked for `asked`. Completed runs set it; an incomplete one may only raise it, so as
    /// the only history it never takes the booking below that of a shape without any.
    static long booking(long asked, JobKind kind, boolean filtered, Past past) {
        if (!learns(kind)) {
            return asked;
        }

        var proven = past.completed()
                         .map(LearnedBooking::withMargin)
                         .or(kind == JobKind.MUTATE || filtered
                             ? UNPROVEN
                             : asked);

        return Math.min(asked,
                        Math.max(proven,
                                 past.incomplete().map(LearnedBooking::withMargin).or(0L)));
    }

    /// The 1.4 is taken in integers and rounded up.
    private static long withMargin(long use) {
        return Math.max(FLOOR, Math.ceilDiv(use * 14, 10));
    }

    /// Whether a run did all its job does, so that its use may set or lower a booking: a build that passed, or a mutation run with a verdict
    /// for every mutant, survivors included. Any other (a compile error, a red test Maven stopped at, a timeout, an own kill) may have
    /// ended before its peak.
    static boolean completed(Spec spec, TicketRecord record, Verdict verdict) {
        return ! hitOwnLimit(verdict, record.memOwnOomKills()) && (spec.kind() == JobKind.MUTATE
                                                                   ? everyMutantJudged(spec, record)
                                                                   : verdict instanceof Verdict.Passed);
    }

    private static boolean everyMutantJudged(Spec spec, TicketRecord record) {
        return record.mutate()
                     .flatMap(block -> MutateBlock.completeness(spec, block).option())
                     .filter(status -> status instanceof MutateStatus.Complete)
                     .isPresent();
    }

    /// The use a finished run leaves as evidence, none when it is no evidence: a run that is lost, cancelled or refused, or has neither
    /// a pinned peak nor an own kill. A peak of 0 is no reading. A run that hit its own limit (`FAILED(oom)`, or an own OOM kill)
    /// counts with the limit it ran under when that is higher, so the next booking rises.
    static Option<Long> use(Verdict verdict, Option<Long> pinned, Option<Long> ownKills, long limit) {
        if (Ticket.saysNothingAboutItsUse(verdict)) {
            return Option.none();
        }

        var read = reading(pinned);

        return hitOwnLimit(verdict, ownKills)
               ? Option.some(Math.max(read.or(0L), limit))
               : read;
    }

    /// The sampled peak, none when it is 0: a job that ran used some memory.
    static Option<Long> reading(Option<Long> pinned) {
        return pinned.filter(bytes -> bytes > 0);
    }

    static boolean hitOwnLimit(Verdict verdict, Option<Long> ownKills) {
        var failedOom = verdict instanceof Verdict.Failed failed && failed.kind() == FailureKind.OOM;

        return failedOom || ownKills.filter(kills -> kills > 0)
                                    .isPresent();
    }

    record unused() implements LearnedBooking {}
}
