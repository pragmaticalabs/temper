package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// Why the unit layer refuses to start a unit or to read what a unit left. Each names the one value that was wrong, never a
/// default that would let the unit start or the exit be made up.
public sealed interface UnitError extends Cause {
    /// A budget of zero or less: `MemoryMax` would not be the job's `b`.
    record NoBudget(String budget, String message) implements UnitError {
        public NoBudget(String budget, String message) {
            this.budget = budget;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<NoBudget, String> FACTORY = Causes.forOneValue("A unit needs a budget above zero, not %s",
                                                                        NoBudget::new);

        public static NoBudget noBudget(long budget) {
            return FACTORY.apply(Long.toString(budget));
        }
    }

    /// A spec with no run deadline: the unit would start unbounded (C-S11-DEADLINE).
    record NoRunDeadline(String ticket, String message) implements UnitError {
        public NoRunDeadline(String ticket, String message) {
            this.ticket = ticket;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<NoRunDeadline, String> FACTORY = Causes.forOneValue("Ticket %s has no run deadline, so its unit would start unbounded",
                                                                             NoRunDeadline::new);

        public static NoRunDeadline noRunDeadline(String ticket) {
            return FACTORY.apply(ticket);
        }
    }

    /// A uid that is not digits: `DOCKER_HOST` would name no rootless socket.
    record NotAUid(String uid, String message) implements UnitError {
        public NotAUid(String uid, String message) {
            this.uid = uid;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<NotAUid, String> FACTORY = Causes.forOneValue("Not a numeric uid: %s", NotAUid::new);

        public static NotAUid notAUid(String uid) {
            return FACTORY.apply(uid);
        }
    }

    /// A job script that is not an absolute path.
    record NotAJobScript(String path, String message) implements UnitError {
        public NotAJobScript(String path, String message) {
            this.path = path;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<NotAJobScript, String> FACTORY = Causes.forOneValue("Not an absolute job script path: %s",
                                                                             NotAJobScript::new);

        public static NotAJobScript notAJobScript(String path) {
            return FACTORY.apply(path);
        }
    }

    /// A unit that has no main exit yet: there is no exit to give.
    record NotEnded(String unit, String message) implements UnitError {
        public NotEnded(String unit, String message) {
            this.unit = unit;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<NotEnded, String> FACTORY = Causes.forOneValue("Unit %s has not ended: it reports no main exit",
                                                                        NotEnded::new);

        public static NotEnded notEnded(String unit) {
            return FACTORY.apply(unit);
        }
    }

    /// A `show` value the exit table has no row for (an exit code kind, a signal number, a load state): never mapped to a
    /// made-up exit.
    record Unknown(String what, String message) implements UnitError {
        public Unknown(String what, String message) {
            this.what = what;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<Unknown, String> FACTORY = Causes.forOneValue("The exit table has no row for %s", Unknown::new);

        public static Unknown unknown(String what) {
            return FACTORY.apply(what);
        }
    }

    /// The reports' findings (counts, manifest result, summary) of a run that the seal could not get: the record is not sealed on a
    /// default zero.
    record FindingsNotProduced(String ticket, String message) implements UnitError {
        public FindingsNotProduced(String ticket, String message) {
            this.ticket = ticket;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<FindingsNotProduced, String> FACTORY = Causes.forOneValue("No findings for ticket %s: its record is not sealed on made-up counts",
                                                                                   FindingsNotProduced::new);

        public static FindingsNotProduced findingsNotProduced(String ticket) {
            return FACTORY.apply(ticket);
        }
    }

    /// A seal of a ticket that already has its `record.json`: the agent never re-seals (IB4), so nothing is read, written or stopped.
    record AlreadySealed(String ticket, String message) implements UnitError {
        public AlreadySealed(String ticket, String message) {
            this.ticket = ticket;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<AlreadySealed, String> FACTORY = Causes.forOneValue("Ticket %s is already sealed: its record is never rewritten",
                                                                             AlreadySealed::new);

        public static AlreadySealed alreadySealed(String ticket) {
            return FACTORY.apply(ticket);
        }
    }

    /// A release of a unit whose ticket has no `record.json` yet: seal, then release, never the other way round (D801).
    record NotSealed(String ticket, String message) implements UnitError {
        public NotSealed(String ticket, String message) {
            this.ticket = ticket;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<NotSealed, String> FACTORY = Causes.forOneValue("Ticket %s is not sealed: its unit is not released before its record exists",
                                                                         NotSealed::new);

        public static NotSealed notSealed(String ticket) {
            return FACTORY.apply(ticket);
        }
    }

    /// The record's file could not be written: a step of fsync-then-rename failed, so there is no `record.json` and nothing was sealed.
    record RecordNotWritten(String path, String reason, String message) implements UnitError {
        public RecordNotWritten(String path, String reason, String message) {
            this.path = path;
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<RecordNotWritten, String, String> FACTORY = Causes.forTwoValues("Cannot write %s: %s",
                                                                                         RecordNotWritten::new);

        public static RecordNotWritten recordNotWritten(String path, String reason) {
            return FACTORY.apply(path, reason);
        }
    }

    /// The archive of a run could not be read, built or kept: nothing was sealed.
    record ArchiveNotBuilt(String path, String reason, String message) implements UnitError {
        public ArchiveNotBuilt(String path, String reason, String message) {
            this.path = path;
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<ArchiveNotBuilt, String, String> FACTORY = Causes.forTwoValues("Cannot build or keep the archive at %s: %s",
                                                                                        ArchiveNotBuilt::new);

        public static ArchiveNotBuilt archiveNotBuilt(String path, String reason) {
            return FACTORY.apply(path, reason);
        }
    }
}
