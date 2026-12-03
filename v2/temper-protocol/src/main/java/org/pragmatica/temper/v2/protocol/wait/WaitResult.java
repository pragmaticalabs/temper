package org.pragmatica.temper.v2.protocol.wait;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The result file of `temper wait` (§10.3): `code`, `outcome`, every subject, the alarms and the times. The code of a
/// finished wait is the first outcome, in the fixed order 14, 10, 11, 15, 12, 13, 23, 0, that any subject reached; at the
/// deadline it is 24 when any ticket subject is then host-silent, else 20; 21 and 22 end the wait at once. `code` is computed
/// by the factory from the subjects and the end, never supplied.
public record WaitResult(int code,
                         WaitOutcome outcome,
                         List<WaitSubject> subjects,
                         List<String> alarms,
                         UtcInstant startedAt,
                         UtcInstant endedAt) {
    public WaitResult(int code,
                      WaitOutcome outcome,
                      List<WaitSubject> subjects,
                      List<String> alarms,
                      UtcInstant startedAt,
                      UtcInstant endedAt) {
        this.code = code;
        this.outcome = outcome;
        this.subjects = subjects;
        this.alarms = alarms;
        this.startedAt = startedAt;
        this.endedAt = endedAt;
        Components.nonNull(this);
    }

    private static final Fn1<Cause, String> NO_TERMINAL_SUBJECT = Causes.forOneValue("No subject reached a terminal outcome: %s");

    private static final List<WaitOutcome> FIXED_ORDER = List.of(WaitOutcome.LOST,
                                                                 WaitOutcome.FAILED,
                                                                 WaitOutcome.EMPTY,
                                                                 WaitOutcome.INCOMPLETE,
                                                                 WaitOutcome.REFUSED,
                                                                 WaitOutcome.CANCELLED,
                                                                 WaitOutcome.EJECTED,
                                                                 WaitOutcome.OK);

    private static final Fn1<Cause, WaitOutcome> INCONSISTENT = Causes.forOneValue("No wait ends with this code and outcome for these subjects: %s");

    /// Every way in is checked by the type itself: the canonical constructor refuses a code that is not the outcome's and an
    /// outcome that no end of a wait over these subjects yields, so the reader accepts exactly what the factory writes. A
    /// constructor has no failure channel but an exception; the JSON read turns it into a typed failure.
    public WaitResult(int code,
                      WaitOutcome outcome,
                      List<WaitSubject> subjects,
                      List<String> alarms,
                      UtcInstant startedAt,
                      UtcInstant endedAt) {
        outcome = consistent(code, outcome, subjects).unwrap();
        subjects = List.copyOf(subjects);
        alarms = List.copyOf(alarms);
        this.code = code;
        this.outcome = outcome;
        this.subjects = subjects;
        this.alarms = alarms;
        this.startedAt = startedAt;
        this.endedAt = endedAt;
        Components.nonNull(this);
    }

    public static Result<WaitResult> waitResult(WaitEnd end,
                                                List<WaitSubject> subjects,
                                                List<String> alarms,
                                                UtcInstant startedAt,
                                                UtcInstant endedAt) {
        return outcomeOf(end, subjects).map(outcome -> new WaitResult(ExitCodes.exitCode(outcome),
                                                                      outcome,
                                                                      subjects,
                                                                      alarms,
                                                                      startedAt,
                                                                      endedAt));
    }

    private static Result<WaitOutcome> consistent(int code, WaitOutcome outcome, List<WaitSubject> subjects) {
        return Verify.ensure(outcome, Verify.Is::notNull, INCONSISTENT)
                     .filter(INCONSISTENT,
                             found -> ExitCodes.exitCode(found) == code)
                     .filter(INCONSISTENT,
                             found -> reachable(found, subjects));
    }

    private static boolean reachable(WaitOutcome outcome, List<WaitSubject> subjects) {
        return Stream.of(WaitEnd.values()).anyMatch(end -> outcomeOf(end, subjects).fold(cause -> false,
                                                                                         found -> found == outcome));
    }

    private static Result<WaitOutcome> outcomeOf(WaitEnd end, List<WaitSubject> subjects) {
        return switch (end) {
            case ALL_TERMINAL -> terminalOutcome(subjects);
            case DEADLINE -> Result.success(deadlineOutcome(subjects));
            case UNREACH -> Result.success(WaitOutcome.UNREACH);
            case ORPHANED -> Result.success(WaitOutcome.ORPHANED);
        };
    }

    private static Result<WaitOutcome> terminalOutcome(List<WaitSubject> subjects) {
        return Option.from(FIXED_ORDER.stream().filter(candidate -> reached(subjects, candidate)).findFirst()).toResult(NO_TERMINAL_SUBJECT.apply(String.valueOf(subjects.size())
                                                                                                                                                 + " subjects"));
    }

    private static boolean reached(List<WaitSubject> subjects, WaitOutcome candidate) {
        return subjects.stream()
                       .anyMatch(subject -> subject.outcome() == candidate);
    }

    private static WaitOutcome deadlineOutcome(List<WaitSubject> subjects) {
        return subjects.stream()
                       .anyMatch(WaitSubject::hostSilent)
               ? WaitOutcome.HOST_SILENT
               : WaitOutcome.DEADLINE;
    }
}
