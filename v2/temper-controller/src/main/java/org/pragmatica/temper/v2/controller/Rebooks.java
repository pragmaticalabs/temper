package org.pragmatica.temper.v2.controller;

import java.time.Duration;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.Rebook;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;


/// #538, C-T538: the controller re-books a ticket that sealed with an infrastructure cause, once, with the same spec. The decision is a pure function of the
/// sealed row and its cause (`TicketCause.rebook`): the cause is computed when read, so it is computed here from the same record or verdict, in the
/// transaction that writes the seal. A re-book is never re-booked: a second seal with a re-bookable cause is final and `exhausted`.
/// #553: a run whose record counts a failed testcase is a result, whatever its cause: it is neither re-booked nor `exhausted`, so no later green hides it.
/// #550: a script counts no testcases, so a script that started and exited non-zero is a result in the same way. One that never started, or was lost, is not.
/// temper#576: one more cause re-books, an own-limit kill (kernel or JVM) of a build or mutate run booked below what it asked; under the same rules. Every re-book is booked at asked.
/// O-1224: a kill that is not the run's own limit (`LOST(queue-oom)`, `LOST(host-oom)`; overbooked hosts make it likelier) re-books, also over a testcase that failed when the kill was inside the run (`killedByOthers`).
/// #563: a run somebody cancelled is never booked again, whatever its cause: the lane asked for the end, so it is neither re-booked nor `exhausted`.
public sealed interface Rebooks {
    /// What a ticket sealed with, as far as a re-book reads it: the cause, unchanged for every reader, and whether the run is a result that stands: its record counts a failed testcase, it is a script's own non-zero exit, or a cancel was asked for.
    /// `FAILED(tests)` is VR1 rule 6 over that same count, so the count covers it, and covers the `LOST` runs that failed a test before the host lost them. The one exception is a JVM out of heap below asked (`testFailed`).
    /// `underBooked` is temper#576: a build or mutate run that hit its own limit (kernel kill or JVM) with a budget below what the lane asked.
    record SealCause(TicketCause cause, boolean standing, boolean underBooked) {
        static SealCause sealCause(TicketCause cause, boolean standing, boolean underBooked) {
            return new SealCause(cause, standing, underBooked);
        }

        /// The one check of #553, and the only way from a seal to a re-book: `replacing` and `exhausted` take a `SealCause`, never a bare cause.
        public Rebook rebook() {
            return standing
                   ? Rebook.NO
                   : booked();
        }

        private Rebook booked() {
            return underBooked
                   ? Rebook.ONCE
                   : cause.rebook();
        }
    }

    /// The cause a ticket sealed with through its record (a host seal).
    static Result<SealCause> causeOf(Ticket ticket, TicketRecord record) {
        return Reading.ofRecord(record).map(served -> ofServed(ticket,
                                                               record,
                                                               served.cause().or(TicketCause.NONE)));
    }

    private static SealCause ofServed(Ticket ticket, TicketRecord record, TicketCause cause) {
        var underBooked = underBooked(ticket.submission(), cause);

        return SealCause.sealCause(cause,
                                   record.cancelRequested() || (!killedByOthers(record, cause) && failedByItself(ticket,
                                                                                                                 record,
                                                                                                                 underBooked,
                                                                                                                 cause)),
                                   underBooked);
    }

    /// O-1224: the kernel killed a process of this run for a limit that is not the run's own (`temper.slice`, the host): a test or a script that failed around that kill says nothing about the commit, so it does not stand and the run is booked again.
    /// A run in the same window that lost no process keeps the rule of #553 and #550. MARKED GUESS: a script is repeated too, as one whose unit vanished is.
    private static boolean killedByOthers(TicketRecord record, TicketCause cause) {
        return cause == TicketCause.OOM && record.deltas()
                                                 .ownOomKill() > 0;
    }

    private static boolean failedByItself(Ticket ticket, TicketRecord record, boolean underBooked, TicketCause cause) {
        return testFailed(record, underBooked, cause) || scriptFailed(ticket, record);
    }

    /// #553's rule with its one exception (C-T-MEMBOOK am2, temper#577): a JVM takes its default heap from the booked limit, so a testcase that failed in a run where a JVM ran out of heap below asked is no result of the product. The kernel's own kill has no such exception.
    private static boolean testFailed(TicketRecord record, boolean underBooked, TicketCause cause) {
        return record.counts()
                     .failed() > 0
               && !(underBooked && cause == TicketCause.OOM_JVM);
    }

    private static boolean underBooked(Submission submission, TicketCause cause) {
        var kind = submission.spec().kind();

        return (cause == TicketCause.OOM_OWN || cause == TicketCause.OOM_JVM)
               && (kind == JobKind.BUILD || kind == JobKind.MUTATE)
               && submission.budget() < submission.asked();
    }

    /// The agent names a cause for every script job that ended before its script started (`ReportFindings.cause`) and none for one that started, so a script's exit with no cause is the script's own. `CauseTable.jobExited` is no cause: it only repeats the exit.
    /// It is the script's own also when docker restarted meanwhile (C-T552-R2): the verdict stays `LOST(docker-restart)` and the lane submits again.
    private static boolean scriptFailed(Ticket ticket, TicketRecord record) {
        return ticket.submission()
                     .spec()
                     .kind() == JobKind.SCRIPT
               && record.exit() instanceof Exit.Exited(int rc)
               && rc != 0
               && record.cause()
                        .map(CauseTable::leadingReason)
                        .filter(reason -> !reason.equals(CauseTable.jobExited(rc)))
                        .isEmpty();
    }

    /// The cause of a seal the controller wrote itself (`LOST(agent-unknown | host-retired)`); none for any other state. Such a ticket has no record, and a
    /// late one is refused (`TicketAlreadySealed`), so it counts no failed testcase. A row that held a cancel sealed `CANCELLED` (`Ticket.cancelledOr`), which never re-books.
    static SealCause causeOf(Ticket ticket) {
        return SealCause.sealCause(ticket.state() instanceof Sealed sealed
                                   ? Reading.ofVerdict(ticket,
                                                       sealed.verdict())
                                            .cause()
                                            .or(TicketCause.NONE)
                                   : TicketCause.NONE,
                                   false,
                                   false);
    }

    /// True when `ticket` is itself a re-book and sealed in a way that would have re-booked: the seal is final and the operator is alarmed.
    static boolean exhausted(Ticket ticket, SealCause seal) {
        return ticket.submission()
                     .rebook()
                     .isPresent() && seal.rebook() != Rebook.NO;
    }

    /// Every re-book is booked at what the lane asked (temper#576): it is the last run, so an own-limit kill below asked would end it without one at asked.
    /// The submission that replaces `original`, sealed with `seal` on `ranOn`, at `now`; none when the seal never re-books or `original` is a re-book.
    static Option<Result<Submission>> replacing(Ticket original,
                                                SealCause seal,
                                                Option<HostName> ranOn,
                                                UtcInstant now) {
        return seal.rebook() == Rebook.NO || original.submission()
                                                     .rebook()
                                                     .isPresent()
               ? Option.none()
               : Option.some(booked(original.submission(),
                                    original.submission().asked(),
                                    seal.rebook() == Rebook.OTHER_HOST,
                                    ranOn,
                                    now));
    }

    private static Result<Submission> booked(Submission original,
                                             long budget,
                                             boolean hard,
                                             Option<HostName> ranOn,
                                             UtcInstant now) {
        return UtcInstant.utcInstant(now.value().plus(queueWindow(original))).map(due -> Submission.submission(TicketId.fresh(),
                                                                                                               original.spec(),
                                                                                                               original.priority(),
                                                                                                               now,
                                                                                                               due,
                                                                                                               budget,
                                                                                                               original.pin(),
                                                                                                               original.source(),
                                                                                                               Option.none(),
                                                                                                               Option.some(RebookLink.rebookLink(original.id(),
                                                                                                                                                 ranOn,
                                                                                                                                                 hard,
                                                                                                                                                 false))));
    }

    /// The re-book waits as long as the original was allowed to, from its own submit time.
    private static Duration queueWindow(Submission original) {
        return Duration.between(original.submittedAt().value(),
                                original.deadline().value());
    }

    record unused() implements Rebooks {}
}
