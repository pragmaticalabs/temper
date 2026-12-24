package org.pragmatica.temper.v2.protocol.verdict;

import java.util.List;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// VR1: twelve rules, in this order, first match wins (design §7). `RULES` is the one ordered list, `verdict` the only reader
/// of it. A record no rule matches is an error, never `PASSED` (C-V1): rule 9 names `exited(0)` with its required findings read. Rule 10
/// (C-SEAL-FINDINGS, C-SEAL-FINDINGS-A): an `exited(0)` whose findings the spec expects (`Spec.expectsFindings`) and the record does not carry
/// (`FindingsAbsent`) is `LOST(findings-absent)`, never `PASSED` and never an error; a spec that expects none (an exec unit running no test goal)
/// passes without them: the seal always reaches a record, and what the missing findings mean is decided here, once. Every other exit and every
/// non-zero `rc` reads the same with or without findings (rules 1-4 and 7 do not read them).
public sealed interface VerdictRules {
    /// A3 L1: the version of this table; a verdict is stored with it. Version 3 (C-SEAL-FINDINGS-A): rule 9 and rule 10 read whether the spec expects findings,
    /// so an `exited(0)` with findings absent is `PASSED` for a spec that expects none; a verdict stored at version 2 read it `LOST(findings-absent)`. A change
    /// Version 4 (L2, C-S6-SPLIT G6): rule 7 reads a mutate record that exited 16 (control-red) and holds no kill verdict as `FAILED(control-red)`, and one that exited 12
    /// (a job refused before the control) as `REFUSED(preflight-undecided)`, not `FAILED(rc)`; the corpus below holds records of both (`controlRedRecords`), so the digest moved and is pinned under 4. A change
    /// of what any rule decides changes the digest `VerdictRulesDigestTest` pins, and fails it until this number is bumped and the new digest pinned.
    /// Version 5 (#329): the window `unreadable` is a value of the corpus, and `oom` under it is `LOST(host-oom)` like `none` and `other` (no proof of the run's own limit); the digest moved and is pinned under 5.
    /// Version 6 (#436): rule 4 reads a non-zero exit whose own subtree recorded an OOM kill as `FAILED(oom)`, not as a product result.
    /// Version 7 (#414): rule 5 reads a selection whose testcases all skipped themselves as `EMPTY`, like one with no testcase; `Counts` carries `skipped`.
    /// Also version 7 (#414): rule 11, before rule 9, reads an `exited(0)` whose cause is `docker-unavailable` or `docker-probe-infra` as `LOST` with that reason.
    /// Version 8 (#484): rule 4 reads a second clause, a non-zero exit whose cause leads with `oom-jvm` (a JVM's own `OutOfMemoryError` in the build log, read by the agent) is `FAILED(oom)`, after the own-kill clause, which keeps `oom-own`; the digest moved and is pinned under 8.
    /// Version 9 (#563): rule 2 reads a `lost` exit with the cancel flag as `CANCELLED`, like a `stopped` one: the agent stops the unit and reads it after systemd unloaded it, so a cancelled run's exit is `lost(unit-vanished)`.
    /// Version 10 (#577): rule 4 reads a build or a mutate that exited 0 while its own subtree recorded an OOM kill as `FAILED(oom)`: a test fork killed at the run's limit under `-Dmaven.test.failure.ignore` or `-fn` is no test result.
    /// Also version 10 (#577): rule 3 reads such a build or mutate as `LOST` when its own limit does not explain the kill: with the window's reason, `host-oom` for `other`, and `signal` for `none` or `unreadable`, where the origin of the kill is not known (the agent writes no such record today; `signal` blames no host and is never re-booked). A kill inside it never leaves it `PASSED`.
    /// Version 11 (#596): rule 3 reads a non-zero exit whose cause leads with `no-output` (`job.sh` ended a job that hung while no test ran) as `LOST(no-output)`, before the kill windows, unless a failed testcase is on record.
    /// Also version 11 (#596): rule 12, before rule 6, reads one whose cause leads with `no-output-in-tests` (it hung and a test may have run) as `FAILED(no-output)`.
    int VERDICT_RULES_VERSION = 11;
    /// The leading reason the agent writes for a job that hung when `job.sh` could not prove that no test ran (#596).
    String HUNG_IN_TESTS = "no-output-in-tests";

    /// One rule: its number in VR1 and its match, `none` when it does not apply.
    record Rule(int number, Fn1<Option<Verdict>, TicketRecord> match) {
        public Rule(int number, Fn1<Option<Verdict>, TicketRecord> match) {
            this.number = number;
            this.match = match;
            Components.nonNull(this);
        }

        public static Rule rule(int number, Fn1<Option<Verdict>, TicketRecord> match) {
            return new Rule(number, match);
        }
    }

    /// The rule that fired and what it said.
    record Match(int rule, Verdict verdict) {
        public Match(int rule, Verdict verdict) {
            this.rule = rule;
            this.verdict = verdict;
            Components.nonNull(this);
        }

        public static Match match(int rule, Verdict verdict) {
            return new Match(rule, verdict);
        }
    }

    List<Rule> RULES = List.of(Rule.rule(1, VerdictRules::refused),
                               Rule.rule(2, VerdictRules::cancelled),
                               Rule.rule(3, VerdictRules::lost),
                               Rule.rule(4, VerdictRules::ownLimit),
                               Rule.rule(5, VerdictRules::empty),
                               Rule.rule(12, VerdictRules::hungInTests),
                               Rule.rule(6, VerdictRules::failedTests),
                               Rule.rule(7, VerdictRules::failedRc),
                               Rule.rule(8, VerdictRules::missingClasses),
                               Rule.rule(11, VerdictRules::dockerBlocked),
                               Rule.rule(9, VerdictRules::passed),
                               Rule.rule(10, VerdictRules::findingsAbsent));

    /// The first rule that matches the record.
    static Option<Match> firstMatch(TicketRecord record) {
        return firstMatch(RULES, record);
    }

    private static Option<Match> firstMatch(List<Rule> rules, TicketRecord record) {
        return Option.from(rules.stream()
                                .map(rule -> rule.match()
                                                 .apply(record)
                                                 .map(verdict -> Match.match(rule.number(),
                                                                             verdict)))
                                .filter(Option::isPresent)
                                .findFirst()).flatMap(found -> found);
    }

    static Result<Verdict> verdict(TicketRecord record) {
        return firstMatch(record).map(Match::verdict)
                         .toResult(NoRuleMatches.noRuleMatches(record.id()));
    }

    /// The seal's verdict (#445, #461): the verdict the table gives the record, stored with the table's version, and `UNDECIDED` for a record no rule matches. Total: a seal
    /// always has a verdict to store; the version is the one the verdict was derived under, and a reader serves both as stored.
    static StoredVerdict sealed(TicketRecord record) {
        return sealedBy(RULES, record);
    }

    /// `sealed` over a given table: the one place an unmatched record becomes `UNDECIDED`.
    static StoredVerdict sealedBy(List<Rule> rules, TicketRecord record) {
        return StoredVerdict.storedVerdict(firstMatch(rules, record).map(Match::verdict)
                                                     .or(Verdict.Undecided.undecided()),
                                           VERDICT_RULES_VERSION);
    }

    /// Rule 9's predicate alone: only `exited(0)` without a missing requirement earns `PASSED`: the findings were read, or the spec expects none.
    static boolean passedRule(TicketRecord record) {
        return record.exitedZero() && !record.lacksRequiredFindings();
    }

    /// Rule 10's predicate alone: an `exited(0)` whose findings the spec requires and the record does not carry.
    static boolean findingsAbsentRule(TicketRecord record) {
        return record.exitedZero() && record.lacksRequiredFindings();
    }

    /// VR1 rule 5's predicate: `rc = 0` with a non-empty manifest and no testcase that ran: none at all, or every one skipped itself (#414).
    static boolean emptyRule(TicketRecord record) {
        return record.rcIsZero()
               && record.manifest()
                        .hasExpected()
               && record.counts()
                        .ran() == 0;
    }

    /// "Would not pass": the run's own outcome is not a pass, so a kill the run's limit does not explain takes it over.
    static boolean wouldNotPass(TicketRecord record) {
        return ! record.exitedZero() || anyTestFailed(record) || emptyRule(record) || hasMissingClasses(record);
    }

    private static boolean anyTestFailed(TicketRecord record) {
        return record.counts()
                     .failed() > 0;
    }

    private static boolean hasMissingClasses(TicketRecord record) {
        return ! record.manifest()
                       .missing()
                       .isEmpty();
    }

    private static Option<Verdict> matching(boolean applies, Verdict verdict) {
        return applies
               ? some(verdict)
               : none();
    }

    private static Option<Verdict> refused(TicketRecord record) {
        return record.exit() instanceof Exit.Refused refused
               ? some(Verdict.Refused.refused(refused.reason()))
               : none();
    }

    private static Option<Verdict> cancelled(TicketRecord record) {
        return matching(record.cancelRequested() && endedWithoutResult(record.exit()),
                        Verdict.Cancelled.cancelled());
    }

    /// The exits a cancel explains: the run was stopped, or was gone when it was read. Every other exit is what the run came to by itself, and it stands.
    private static boolean endedWithoutResult(Exit exit) {
        return switch (exit) {
            case Exit.Stopped _, Exit.Lost _ -> true;
            case Exit.Exited _, Exit.Oom _, Exit.Timeout _, Exit.Refused _ -> false;
        };
    }

    /// Rule 3, clauses in this order: the exit's own `lost(r)`; a job that hung while no test ran (#596); a run that would not pass inside a kill window the run's limit
    /// does not explain, or a build or mutate with a kill inside it that exited 0 in one (#577); `oom` with no window of the run's own
    /// (`unreadable` proves none), and such an exit 0 in `other` that would otherwise pass; a stop no cancel asked for (C-V1), and such an exit 0 whose kill
    /// has no known origin.
    private static Option<Verdict> lost(TicketRecord record) {
        return lostExit(record).orElse(() -> lostWithoutOutput(record))
                       .orElse(() -> lostInWindow(record))
                       .orElse(() -> lostOomWithoutOwnWindow(record))
                       .orElse(() -> lostSignal(record));
    }

    private static Option<Verdict> lostExit(TicketRecord record) {
        return record.exit() instanceof Exit.Lost lost
               ? some(Verdict.Lost.lost(lost.reason()))
               : none();
    }

    /// #596: the exit is the watcher's and no result of the run, so no kill on record takes it over; a failed testcase does, a test that failed is never lost (MARKED GUESS).
    private static Option<Verdict> lostWithoutOutput(TicketRecord record) {
        return matching(record.rcIsNonZero()
                        && !anyTestFailed(record)
                        && CauseTable.namesCause(record, TicketCause.NO_OUTPUT),
                        Verdict.Lost.lost(LostReason.NO_OUTPUT));
    }

    private static Option<Verdict> lostInWindow(TicketRecord record) {
        return wouldNotPass(record) || killBeneathZeroExitOfARun(record)
               ? record.window()
                       .lostReason()
                       .map(Verdict.Lost::lost)
               : none();
    }

    private static Option<Verdict> lostOomWithoutOwnWindow(TicketRecord record) {
        return matching((record.exit() instanceof Exit.Oom && isNoneOrOther(record.window())) || (wouldPassOverAKill(record) && record.window() == WindowKills.OTHER),
                        Verdict.Lost.lost(LostReason.HOST_OOM));
    }

    private static boolean wouldPassOverAKill(TicketRecord record) {
        return killBeneathZeroExitOfARun(record) && !wouldNotPass(record);
    }

    private static boolean isNoneOrOther(WindowKills window) {
        return window == WindowKills.NONE || window == WindowKills.OTHER || window == WindowKills.UNREADABLE;
    }

    private static boolean originUnknown(WindowKills window) {
        return window == WindowKills.NONE || window == WindowKills.UNREADABLE;
    }

    private static Option<Verdict> lostSignal(TicketRecord record) {
        return matching((record.exit() instanceof Exit.Stopped && !record.cancelRequested()) || (wouldPassOverAKill(record) && originUnknown(record.window())),
                        Verdict.Lost.lost(LostReason.SIGNAL));
    }

    private static Option<Verdict> ownLimit(TicketRecord record) {
        return switch (record.exit()) {
            case Exit.Timeout _ -> some(Verdict.Failed.failed(FailureKind.TIMEOUT));
            case Exit.Oom _ -> matching(record.window() == WindowKills.OWN, Verdict.Failed.failed(FailureKind.OOM));
            case Exit.Exited _ -> matching(ownKillBeneathNonZeroExit(record) || (killBeneathZeroExitOfARun(record) && ownKill(record)) || jvmOomeBeneathNonZeroExit(record),
                                           Verdict.Failed.failed(FailureKind.OOM));
            case Exit.Stopped _, Exit.Refused _, Exit.Lost _ -> none();
        };
    }

    /// C-436-1: a unit that exited non-zero while its own subtree recorded an OOM kill lost a child (a test fork, a compiler) to the run's own
    /// limit, so it reads as the `oom` limit, never as a product result: a build as `FAILED(oom)` instead of `FAILED(rc)` or `FAILED(tests)`, a
    /// mutate control (rc 16) instead of `FAILED(control-red)`. No testcase guard: a fork killed mid-suite still leaves testcases behind.
    private static boolean ownKillBeneathNonZeroExit(TicketRecord record) {
        return record.rcIsNonZero() && ownKill(record);
    }

    /// #577 (CTO): a kill is never a test result, so a build or a mutate that lost a child and still exited 0 (Maven told to ignore failures) never passes: `FAILED(oom)` at its own limit, else `LOST`. An exec or a script keeps its exit 0 (older
    /// ruling for exec; MARKED GUESS for script), and so does a record whose spec is not known.
    private static boolean killBeneathZeroExitOfARun(TicketRecord record) {
        return record.rcIsZero()
               && record.spec()
                        .map(Spec::kind)
                        .filter(kind -> kind == JobKind.BUILD || kind == JobKind.MUTATE)
                        .isPresent()
               && killInside(record);
    }

    private static boolean ownKill(TicketRecord record) {
        return record.window() == WindowKills.OWN && killInside(record);
    }

    private static boolean killInside(TicketRecord record) {
        return record.deltas()
                     .ownOomKill() > 0;
    }

    /// #484: a unit that exited non-zero and whose cause leads with `oom-jvm` (the agent's whole-log scan found a JVM's own `OutOfMemoryError` message) lost to the JVM's heap or metaspace limit, not to a product result: `FAILED(oom)` instead of
    /// `FAILED(rc)`, `FAILED(tests)` or `FAILED(control-red)`. A zero exit never reads the cause (a passing run that asserts on the text keeps its verdict), and the own-kill clause above it comes first, so the kernel's evidence wins the cause.
    static boolean jvmOomeBeneathNonZeroExit(TicketRecord record) {
        return record.rcIsNonZero() && record.cause()
                                             .map(CauseTable::leadingReason)
                                             .filter(TicketCause.OOM_JVM.text()::equals)
                                             .isPresent();
    }

    /// The cause of a `FAILED(oom)` is `oom-jvm` only when the JVM signal is all there is: no kernel kill beneath the exit, and the exit is the unit's own (`Exit.Exited`), so `Exit.Oom` and the own-kill evidence stay `oom-own`.
    static boolean jvmOomeOnly(TicketRecord record) {
        return record.exit() instanceof Exit.Exited
               && !ownKillBeneathNonZeroExit(record)
               && jvmOomeBeneathNonZeroExit(record);
    }

    private static Option<Verdict> empty(TicketRecord record) {
        return matching(emptyRule(record), Verdict.Empty.empty());
    }

    /// Rule 12 (#596, C-T-HANG): a test that hangs is the commit's failure and must not read as the host's. Before rule 6: the hang is what ended the run, and both are red; after rules 3 and 4, so a kill that explains the hang names it.
    private static Option<Verdict> hungInTests(TicketRecord record) {
        return matching(record.rcIsNonZero() && CauseTable.leadsWith(record, HUNG_IN_TESTS),
                        Verdict.Failed.failed(FailureKind.NO_OUTPUT));
    }

    private static Option<Verdict> failedTests(TicketRecord record) {
        return matching(anyTestFailed(record), Verdict.Failed.failed(FailureKind.TESTS));
    }

    private static Option<Verdict> failedRc(TicketRecord record) {
        return matching(record.rcIsNonZero(), rcVerdict(record));
    }

    /// A non-zero rc reads by what the unit is: a mutate unit that refused its job (MU2, rc 12) is `REFUSED(preflight-undecided)`, one whose control
    /// was red (G6, rc 16) is `FAILED(control-red)`; any other is `FAILED(rc)`.
    private static Verdict rcVerdict(TicketRecord record) {
        if (mutateExit(record, MutateBlock.PREFLIGHT_REFUSED_RC)) {
            return Verdict.Refused.refused(RefusalReason.PREFLIGHT_UNDECIDED);
        }

        return Verdict.Failed.failed(mutateExit(record, MutateBlock.CONTROL_RED_RC)
                                     ? FailureKind.CONTROL_RED
                                     : FailureKind.RC);
    }

    /// A mutate unit that exited with `code` and recorded no kill verdict: a record that carries one is read as the ordinary `FAILED(rc)`.
    private static boolean mutateExit(TicketRecord record, int code) {
        return record.spec()
                     .map(spec -> spec.kind() == JobKind.MUTATE)
                     .or(false)
               && record.rc()
                        .map(rc -> rc == code)
                        .or(false)
               && record.mutate()
                        .map(block -> block.rows()
                                           .values()
                                           .stream()
                                           .noneMatch(MutantOutcome::carriesVerdict))
                        .or(true);
    }

    private static Option<Verdict> missingClasses(TicketRecord record) {
        return matching(hasMissingClasses(record), Verdict.Failed.failed(FailureKind.MISSING_CLASSES));
    }

    /// Rule 11 (#414, C-414-1), placed before rule 9: PASSED requires the docker probe to have passed at the ticket's start. An `exited(0)` whose seal names the cause `docker-unavailable` (no container
    /// could be started) or `docker-probe-infra` (the probe could not judge: an image missing, or no outcome recorded) is `LOST` with that reason, never `PASSED`. It sits after the rules that read
    /// the run's own result (empty, failed tests, missing classes), so those verdicts are kept: a run that failed is no less failed for a bad host, and its counts say so. A red exit is rules 6-7's.
    private static Option<Verdict> dockerBlocked(TicketRecord record) {
        return matching(record.exitedZero() && CauseTable.namesCause(record, TicketCause.DOCKER_UNAVAILABLE),
                        Verdict.Lost.lost(LostReason.DOCKER_UNAVAILABLE)).orElse(() -> matching(record.exitedZero() && CauseTable.namesCause(record,
                                                                                                                                             TicketCause.DOCKER_PROBE_INFRA),
                                                                                                Verdict.Lost.lost(LostReason.DOCKER_PROBE_INFRA)));
    }

    private static Option<Verdict> passed(TicketRecord record) {
        return matching(passedRule(record), Verdict.Passed.passed());
    }

    private static Option<Verdict> findingsAbsent(TicketRecord record) {
        return matching(findingsAbsentRule(record), Verdict.Lost.lost(LostReason.FINDINGS_ABSENT));
    }

    record unused() implements VerdictRules {}
}
