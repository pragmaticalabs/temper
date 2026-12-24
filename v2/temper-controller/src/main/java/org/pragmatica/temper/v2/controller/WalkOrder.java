package org.pragmatica.temper.v2.controller;

import java.util.Comparator;

import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.Spec;


/// The order the walk takes the waiting tickets in (AD4 and the quick jobs of the CTO's ruling of 2026-12-24): priority descending, then a quick
/// job before any other of the same priority when that priority is below [#RAISED], then submit time, then id.
///
/// What drives it: a queue of whole-module builds held a five-minute test run for as long as an hour. The rule moves only the order: no
/// memory and no place is kept free for quick jobs, and a raised ticket (priority 5 and above) is never overtaken by one of lower priority
/// or reordered inside its own. What it costs: the other tickets below [#RAISED] wait longer while quick ones keep coming; nothing here bounds that wait.
///
/// The poll reads its candidates from the table in this same order (`PollTransaction.WALK`, the index `tickets_waiting_order`): the two texts
/// are held equal by `WalkOrderInSqlTest`.
public sealed interface WalkOrder {
    /// From this priority on somebody has ranked the ticket by hand, and the submit time decides alone.
    int RAISED = 5;
    /// The largest booking of a quick job: 4 GiB is what a filtered run asks, 6 GiB its one repeat after a memory kill.
    long QUICK_BUDGET = 6L<< 30;
    /// The longest run deadline of a quick job, 45 minutes.
    int QUICK_DEADLINE_SECONDS = 2700;

    Comparator<Ticket> ORDER = Comparator.comparing((Ticket ticket) -> ticket.submission()
                                                                             .priority(),
                                                    Comparator.reverseOrder())
                                         .thenComparing(ticket -> !goesFirst(ticket.submission()))
                                         .thenComparing(ticket -> ticket.submission()
                                                                        .submittedAt()
                                                                        .value())
                                         .thenComparing(ticket -> ticket.id()
                                                                        .text());

    static boolean goesFirst(Submission submission) {
        return submission.priority() < RAISED && quick(submission.spec(), submission.budget());
    }

    /// A mutation run or a build of named test classes, small and short by what it asked. An exclusive one needs an empty host, so it is not quick.
    static boolean quick(Spec spec, long budget) {
        return budget <= QUICK_BUDGET
               && !spec.exclusive()
               && spec.runDeadlineSeconds()
                      .filter(seconds -> seconds <= QUICK_DEADLINE_SECONDS)
                      .isPresent()
               && runsAPart(spec);
    }

    private static boolean runsAPart(Spec spec) {
        return spec.kind() == JobKind.MUTATE || spec.kind() == JobKind.BUILD && LearnedBooking.filtered(spec);
    }

    record unused() implements WalkOrder {}
}
