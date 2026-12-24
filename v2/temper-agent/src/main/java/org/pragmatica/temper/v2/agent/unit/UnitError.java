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

    /// A ticket whose `accept.json` states no spec: the unit has no kind, no run deadline and no Maven arguments to start with.
    record NoSpec(String ticket, String message) implements UnitError {
        public NoSpec(String ticket, String message) {
            this.ticket = ticket;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<NoSpec, String> FACTORY = Causes.forOneValue("The accept.json of ticket %s states no spec, so its unit cannot be started",
                                                                      NoSpec::new);

        public static NoSpec noSpec(String ticket) {
            return FACTORY.apply(ticket);
        }
    }

    /// A stored spec whose command line this agent refuses (#556): no try changes the accept, so the ticket ends refused and is not run again.
    record CommandRefused(String ticket, String reason, String message) implements UnitError {
        public CommandRefused(String ticket, String reason, String message) {
            this.ticket = ticket;
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<CommandRefused, String, String> FACTORY = Causes.forTwoValues("The stored spec of ticket %s makes no command: %s",
                                                                                       CommandRefused::new);

        public static CommandRefused commandRefused(String ticket, String reason) {
            return FACTORY.apply(ticket, reason);
        }
    }

    /// The preparation of a ticket's workspace outlasted its deadline: the agent gives it up (what the host or the controller did meanwhile is not known).
    record PrepareExpired(String ticket, String message) implements UnitError {
        public PrepareExpired(String ticket, String message) {
            this.ticket = ticket;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<PrepareExpired, String> FACTORY = Causes.forOneValue("The workspace of ticket %s was not prepared within its deadline",
                                                                              PrepareExpired::new);

        public static PrepareExpired prepareExpired(String ticket) {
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

    /// The archive of a ticket failed its second attempt (or a restart found two already begun): it is never tried again, the seal is `LOST(archive-failed)` (C-378). `reason` is what the last attempt failed with.
    record ArchiveAbandoned(String ticket, String reason, String message) implements UnitError {
        public ArchiveAbandoned(String ticket, String reason, String message) {
            this.ticket = ticket;
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<ArchiveAbandoned, String, String> FACTORY = Causes.forTwoValues("The archive of ticket %s failed twice and is not tried again: %s",
                                                                                         ArchiveAbandoned::new);

        public static ArchiveAbandoned archiveAbandoned(String ticket, String reason) {
            return FACTORY.apply(ticket, reason);
        }
    }

    /// The findings read of a ticket was begun twice and never finished (two agents died within it): it is never made again, and the seal records the findings `unreadable` with this reason (C-T492).
    record FindingsAbandoned(String ticket, String begun, String message) implements UnitError {
        public FindingsAbandoned(String ticket, String begun, String message) {
            this.ticket = ticket;
            this.begun = begun;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<FindingsAbandoned, String, String> FACTORY = Causes.forTwoValues("The findings read of ticket %s was begun %s times and never finished; it is not made again",
                                                                                          FindingsAbandoned::new);

        public static FindingsAbandoned findingsAbandoned(String ticket, long begun) {
            return FACTORY.apply(ticket, Long.toString(begun));
        }
    }

    /// The findings read of a ticket ended in a thrown failure (an `Error` such as a heap that ran out included), or its attempt could not be counted: the seal records the findings `unreadable`
    /// with this reason, and the agent goes on (C-T492). `reason` names the thrown type and its message.
    record FindingsReadFailed(String ticket, String reason, String message) implements UnitError {
        public FindingsReadFailed(String ticket, String reason, String message) {
            this.ticket = ticket;
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<FindingsReadFailed, String, String> FACTORY = Causes.forTwoValues("The findings read of ticket %s failed: %s",
                                                                                           FindingsReadFailed::new);

        public static FindingsReadFailed findingsReadFailed(String ticket, String reason) {
            return FACTORY.apply(ticket, reason);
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

    /// The record's file could not be written or made durable: a step before the publish failed, so there is no `record.json`; a failure of the directory sync after the publish leaves the
    /// record in place and reports this cause, and the next seal sees the record and is refused as `AlreadySealed`.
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

    /// A unit file (`unit.json`) of a ticket that already has one: the identity is recorded once, at start, and never replaced.
    record AlreadyRecorded(String ticket, String file, String message) implements UnitError {
        public AlreadyRecorded(String ticket, String file, String message) {
            this.ticket = ticket;
            this.file = file;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<AlreadyRecorded, String, String> FACTORY = Causes.forTwoValues("Ticket %s already has its %s: it is written once and never replaced",
                                                                                        AlreadyRecorded::new);

        public static AlreadyRecorded alreadyRecorded(String ticket, String file) {
            return FACTORY.apply(ticket, file);
        }
    }

    /// A stop of a unit of a ticket whose `unit.json` is not there: the agent stops only a unit whose identity it recorded at start.
    record NoIdentity(String ticket, String message) implements UnitError {
        public NoIdentity(String ticket, String message) {
            this.ticket = ticket;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<NoIdentity, String> FACTORY = Causes.forOneValue("Ticket %s has no recorded unit identity: its unit is not stopped",
                                                                          NoIdentity::new);

        public static NoIdentity noIdentity(String ticket) {
            return FACTORY.apply(ticket);
        }
    }

    /// A job unit to start under a user manager the argument vector was not built for.
    record ManagerMismatch(String given, String argvFor, String message) implements UnitError {
        public ManagerMismatch(String given, String argvFor, String message) {
            this.given = given;
            this.argvFor = argvFor;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<ManagerMismatch, String, String> FACTORY = Causes.forTwoValues("The unit is to start under the manager of uid %s but its argument vector is for uid %s: nothing was run",
                                                                                        ManagerMismatch::new);

        public static ManagerMismatch managerMismatch(String given, String argvFor) {
            return FACTORY.apply(given, argvFor);
        }
    }

    /// The loaded unit of the recorded name is not the one the agent started: its `FragmentPath` or `InvocationID` differs (another v2 job's unit, or a later run).
    record IdentityMismatch(String unit, String detail, String message) implements UnitError {
        public IdentityMismatch(String unit, String detail, String message) {
            this.unit = unit;
            this.detail = detail;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<IdentityMismatch, String, String> FACTORY = Causes.forTwoValues("Unit %s is not the unit the agent started (%s): it is not stopped",
                                                                                         IdentityMismatch::new);

        public static IdentityMismatch identityMismatch(String unit, String detail) {
            return FACTORY.apply(unit, detail);
        }
    }

    /// A started unit whose kernel-reported `ControlGroup` is not the job's cgroup (`BookPaths.jobCgroup`): the argv asked for a placement the kernel did not give.
    record CgroupMisplaced(String unit, String detail, String message) implements UnitError {
        public CgroupMisplaced(String unit, String detail, String message) {
            this.unit = unit;
            this.detail = detail;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<CgroupMisplaced, String, String> FACTORY = Causes.forTwoValues("Unit %s is not in its job cgroup (%s): it is stopped and the job fails",
                                                                                        CgroupMisplaced::new);

        public static CgroupMisplaced cgroupMisplaced(String unit, String detail) {
            return FACTORY.apply(unit, detail);
        }
    }

    /// A loaded unit of the ticket's name that is not picked up (`UnitAdoption`): nothing is recorded or stopped.
    record NotAdopted(String unit, String reason, String message) implements UnitError {
        public NotAdopted(String unit, String reason, String message) {
            this.unit = unit;
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<NotAdopted, String, String> FACTORY = Causes.forTwoValues("Unit %s is loaded and is not picked up: %s",
                                                                                   NotAdopted::new);

        public static NotAdopted notAdopted(String unit, String reason) {
            return FACTORY.apply(unit, reason);
        }
    }

    /// The pick-up of a ticket's unit threw (`UnitAdoption`): nothing is recorded, prepared or started for it, and it is asked again.
    record AdoptionBroke(String ticket, String reason, String message) implements UnitError {
        public AdoptionBroke(String ticket, String reason, String message) {
            this.ticket = ticket;
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<AdoptionBroke, String, String> FACTORY = Causes.forTwoValues("The pick-up of the unit of ticket %s broke: %s",
                                                                                      AdoptionBroke::new);

        public static AdoptionBroke adoptionBroke(String ticket, String reason) {
            return FACTORY.apply(ticket, reason);
        }
    }

    /// A unit that did not load right after `systemd-run` returned: there is no unit to record or to place.
    record NotStarted(String unit, String message) implements UnitError {
        public NotStarted(String unit, String message) {
            this.unit = unit;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<NotStarted, String> FACTORY = Causes.forOneValue("Unit %s is not loaded after its start",
                                                                          NotStarted::new);

        public static NotStarted notStarted(String unit) {
            return FACTORY.apply(unit);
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
