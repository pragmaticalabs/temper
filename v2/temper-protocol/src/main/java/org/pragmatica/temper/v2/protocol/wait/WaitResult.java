package org.pragmatica.temper.v2.protocol.wait;

import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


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
    private static final Fn1<Cause, String> NO_TERMINAL_SUBJECT = Causes.forOneValue("No subject reached a terminal outcome: %s");

    private static final List<WaitOutcome> FIXED_ORDER = List.of(WaitOutcome.LOST,
                                                                 WaitOutcome.FAILED,
                                                                 WaitOutcome.EMPTY,
                                                                 WaitOutcome.INCOMPLETE,
                                                                 WaitOutcome.REFUSED,
                                                                 WaitOutcome.CANCELLED,
                                                                 WaitOutcome.EJECTED,
                                                                 WaitOutcome.OK);

    public WaitResult {
        subjects = List.copyOf(subjects);
        alarms = List.copyOf(alarms);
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
