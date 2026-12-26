package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.Functions.Fn3;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.JobKind;


/// The controller core's refusals. Each is a positive answer of the controller's own state, never a guess about a host.
public sealed interface ControllerError extends Cause {
    /// IB4: an upload from an epoch that does not hold the ticket's lease (`409`).
    record NotLeaseHolder(TicketId id, String message) implements ControllerError {
        static final Fn1<NotLeaseHolder, TicketId> FACTORY = Causes.forOneValue("Not the lease holder of %s",
                                                                                NotLeaseHolder::new);

        public static NotLeaseHolder notLeaseHolder(TicketId id) {
            return FACTORY.apply(id);
        }
    }

    /// IB4: a second, different hash for a record already stored (`409`); the first one is kept.
    record RecordConflict(TicketId id, String message) implements ControllerError {
        static final Fn1<RecordConflict, TicketId> FACTORY = Causes.forOneValue("A different record is stored for %s",
                                                                                RecordConflict::new);

        public static RecordConflict recordConflict(TicketId id) {
            return FACTORY.apply(id);
        }
    }

    /// C-S3-ARCHIVE: an upload over a bound of the archive (`413`); nothing of it is stored.
    record ArchiveTooLarge(String part, long bytes, long limit, String message) implements ControllerError {
        static final Fn3<ArchiveTooLarge, String, Long, Long> FACTORY = Causes.forThreeValues("The %s is %s bytes, over the limit of %s",
                                                                                              ArchiveTooLarge::new);

        public static ArchiveTooLarge archiveTooLarge(String part, long bytes, long limit) {
            return FACTORY.apply(part, bytes, limit);
        }
    }

    /// C-S3-CANCEL: a cancel naming a lane that is neither the ticket's recorded lane nor its parent (`409`); the row stays as it
    /// was. `lane` is the ticket's own, `requested` the one the request named.
    record LaneMismatch(TicketId id, String lane, String requested, String message) implements ControllerError {
        static final Fn3<LaneMismatch, TicketId, String, String> FACTORY = Causes.forThreeValues("Ticket %s is of lane %s, not %s: only its lane or its parent lane cancels it",
                                                                                                 LaneMismatch::new);

        public static LaneMismatch laneMismatch(TicketId id, String lane, String requested) {
            return FACTORY.apply(id, lane, requested);
        }
    }

    /// The ticket table has no `cancel` row for a sealed ticket.
    record TicketAlreadySealed(TicketId id, String message) implements ControllerError {
        static final Fn1<TicketAlreadySealed, TicketId> FACTORY = Causes.forOneValue("Ticket %s is already sealed",
                                                                                     TicketAlreadySealed::new);

        public static TicketAlreadySealed ticketAlreadySealed(TicketId id) {
            return FACTORY.apply(id);
        }
    }

    /// §3.2: an admin verb with no row from the host's state (`undrain` of an ACTIVE host, `readmit` of a live one).
    record HostTransitionRefused(HostName host, String verb, String message) implements ControllerError {
        static final Fn2<HostTransitionRefused, HostName, String> FACTORY = Causes.forTwoValues("Host %s: no %s from its state",
                                                                                                HostTransitionRefused::new);

        public static HostTransitionRefused hostTransitionRefused(HostName host, String verb) {
            return FACTORY.apply(host, verb);
        }
    }

    /// O-1224: an overbook value outside its bounds; nothing is stored.
    record OverbookOutOfRange(Long percent, Long jobs, String message) implements ControllerError {
        static final Fn2<OverbookOutOfRange, Long, Long> FACTORY = Causes.forTwoValues("Overbook %s percent with %s jobs: only " + AnswerBody.MIN_OVERBOOK
                                                                                      + " to " + AnswerBody.MAX_OVERBOOK
                                                                                      + " percent and " + Overbook.MIN_JOBS
                                                                                      + " to " + Overbook.MAX_JOBS
                                                                                      + " jobs",
                                                                                       OverbookOutOfRange::new);

        public static OverbookOutOfRange overbookOutOfRange(Long percent, Long jobs) {
            return FACTORY.apply(percent, jobs);
        }
    }

    /// O-1224: a host below the overbooking floor, or one whose memory for jobs is not known yet; nothing is stored.
    record OverbookBelowFloor(HostName host, Long hNominal, String message) implements ControllerError {
        static final Fn2<OverbookBelowFloor, HostName, Long> FACTORY = Causes.forTwoValues("Host %s has %s bytes for jobs: below 20 GiB, as on the owner's shared machine, a host is never overbooked",
                                                                                           OverbookBelowFloor::new);

        public static OverbookBelowFloor overbookBelowFloor(HostName host, Long hNominal) {
            return FACTORY.apply(host, hNominal);
        }
    }

    /// §5.3: a tunnel post that is neither `starting` nor `down(<result>)` (`up` is derived from a poll, never posted); nothing is stored.
    record TunnelEventRefused(String text, String message) implements ControllerError {
        static final Fn1<TunnelEventRefused, String> FACTORY = Causes.forOneValue("Not a tunnel event: [%s]; only starting or down(<result>)",
                                                                                  TunnelEventRefused::new);

        public static TunnelEventRefused tunnelEventRefused(String text) {
            return FACTORY.apply(text);
        }
    }

    /// F14, the submit's guard: `b` above every ACTIVE, non-draining host's `H_nominal`.
    record BudgetExceedsFleet(Long budget, Long largest, String message) implements ControllerError {
        static final Fn2<BudgetExceedsFleet, Long, Long> FACTORY = Causes.forTwoValues("Budget %d exceeds every ACTIVE host's H_nominal; the largest --mem that fits is %d",
                                                                                       BudgetExceedsFleet::new);

        /// `largest` is in GiB, as `--mem` takes it, rounded down.
        public static BudgetExceedsFleet budgetExceedsFleet(long budget, long largest) {
            return FACTORY.apply(budget, largest);
        }
    }

    /// F14 for a pinned ticket: `b` above the pinned host's `H_nominal`.
    record BudgetExceedsHost(HostName host, Long budget, Long largest, String message) implements ControllerError {
        static final Fn3<BudgetExceedsHost, HostName, Long, Long> FACTORY = Causes.forThreeValues("Budget on %s exceeds its H_nominal: %d; the largest --mem that fits is %d",
                                                                                                  BudgetExceedsHost::new);

        /// `largest` is in GiB, as `--mem` takes it, rounded down.
        public static BudgetExceedsHost budgetExceedsHost(HostName host, long budget, long largest) {
            return FACTORY.apply(host, budget, largest);
        }
    }

    /// A pin names a host the fleet does not have.
    record PinnedHostUnknown(HostName host, String message) implements ControllerError {
        static final Fn1<PinnedHostUnknown, HostName> FACTORY = Causes.forOneValue("No host %s", PinnedHostUnknown::new);

        public static PinnedHostUnknown pinnedHostUnknown(HostName host) {
            return FACTORY.apply(host);
        }
    }

    /// #550: no ACTIVE host has reported that its agent runs `kind`, so the ticket could be offered to none.
    record NoHostRunsKind(JobKind kind, String message) implements ControllerError {
        static final Fn1<NoHostRunsKind, JobKind> FACTORY = Causes.forOneValue("No ACTIVE host has reported that it runs a ticket of kind %s",
                                                                               NoHostRunsKind::new);

        public static NoHostRunsKind noHostRunsKind(JobKind kind) {
            return FACTORY.apply(kind);
        }
    }

    /// #550 for a pinned ticket: the pinned host has not reported that its agent runs `kind`.
    record HostCannotRunKind(HostName host, JobKind kind, String message) implements ControllerError {
        static final Fn2<HostCannotRunKind, HostName, JobKind> FACTORY = Causes.forTwoValues("Host %s has not reported that it runs a ticket of kind %s",
                                                                                             HostCannotRunKind::new);

        public static HostCannotRunKind hostCannotRunKind(HostName host, JobKind kind) {
            return FACTORY.apply(host, kind);
        }
    }

    /// #565: every host that counts reports its mirrors and none is of `repository`. `buildable` are the ones that are, sorted, or `none`.
    record NoHostHoldsRepository(String repository, String buildable, String message) implements ControllerError {
        static final Fn2<NoHostHoldsRepository, String, String> FACTORY = Causes.forTwoValues("No build host has a mirror of %s; repositories that can be built: %s",
                                                                                              NoHostHoldsRepository::new);

        public static NoHostHoldsRepository noHostHoldsRepository(String repository, List<String> buildable) {
            return FACTORY.apply(repository, listed(buildable));
        }
    }

    /// #565 for a pinned ticket: the pinned host reports its mirrors and none is of `repository`. `buildable` are the ones it has, sorted, or `none`.
    record HostLacksRepository(HostName host, String repository, String buildable, String message) implements ControllerError {
        static final Fn3<HostLacksRepository, HostName, String, String> FACTORY = Causes.forThreeValues("Host %s has no mirror of %s; repositories it can build: %s",
                                                                                                        HostLacksRepository::new);

        public static HostLacksRepository hostLacksRepository(HostName host,
                                                              String repository,
                                                              List<String> buildable) {
            return FACTORY.apply(host, repository, listed(buildable));
        }
    }

    private static String listed(List<String> repositories) {
        return repositories.isEmpty()
               ? "none"
               : String.join(", ", repositories);
    }

    /// An `INGESTED` row whose record the `records` table does not hold: the verdict has nothing to be computed from (IB4 writes
    /// the record and the row in one transaction, so this is a broken database, not a request).
    record RecordMissing(TicketId id, String message) implements ControllerError {
        static final Fn1<RecordMissing, TicketId> FACTORY = Causes.forOneValue("No record is stored for the ingested ticket %s",
                                                                               RecordMissing::new);

        public static RecordMissing recordMissing(TicketId id) {
            return FACTORY.apply(id);
        }
    }

    /// C-V228-R2: a poll whose `local_alarms[]` is over a bound of the intake (`400`); nothing of the poll is stored. `what` names the
    /// measure (the count, or the widest alarm in characters).
    record LocalAlarmsOutOfBound(String what, long found, long limit, String message) implements ControllerError {
        static final Fn3<LocalAlarmsOutOfBound, String, Long, Long> FACTORY = Causes.forThreeValues("The poll's local alarms are out of bound: %s is %s, over the limit of %s",
                                                                                                    LocalAlarmsOutOfBound::new);

        public static LocalAlarmsOutOfBound localAlarmsOutOfBound(String what, long found, long limit) {
            return FACTORY.apply(what, found, limit);
        }
    }
}
