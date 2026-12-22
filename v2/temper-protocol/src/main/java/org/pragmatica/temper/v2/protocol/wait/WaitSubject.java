package org.pragmatica.temper.v2.protocol.wait;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.check.Components;


/// One subject of a wait (§10.3), from one read each: `lastReadAt` is the instant of the last successful read of it,
/// `observedAt` the instant of the first read that showed it terminal, `artifactEndedAt` the subject's own end from that same
/// read. A subject that never read terminal has neither of the last two. `code` is the exit code of `outcome`, taken from
/// `ExitCodes`; `verdict` and `recordHash` are those of a ticket subject.
public record WaitSubject(String subject,
                          WaitOutcome outcome,
                          int code,
                          Option<Verdict> verdict,
                          Option<String> recordHash,
                          UtcInstant lastReadAt,
                          Option<UtcInstant> observedAt,
                          Option<UtcInstant> artifactEndedAt,
                          Option<String> rebookedAs) {
    private static final Fn1<Cause, WaitOutcome> CODE_DISAGREES = Causes.forOneValue("The code is not the exit code of the outcome: %s");

    /// Every way in is checked by the type itself: the canonical constructor refuses a `code` that is not the outcome's.
    /// A constructor has no failure channel but an exception; the JSON read turns it into a typed failure.
    public WaitSubject(String subject,
                       WaitOutcome outcome,
                       int code,
                       Option<Verdict> verdict,
                       Option<String> recordHash,
                       UtcInstant lastReadAt,
                       Option<UtcInstant> observedAt,
                       Option<UtcInstant> artifactEndedAt,
                       Option<String> rebookedAs) {
        outcome = agreeing(outcome, code).unwrap();
        this.subject = subject;
        this.outcome = outcome;
        this.code = code;
        this.verdict = verdict;
        this.recordHash = recordHash;
        this.lastReadAt = lastReadAt;
        this.observedAt = observedAt;
        this.artifactEndedAt = artifactEndedAt;
        this.rebookedAs = rebookedAs;
        Components.nonNull(this);
    }

    public static WaitSubject waitSubject(String subject,
                                          WaitOutcome outcome,
                                          Option<Verdict> verdict,
                                          Option<String> recordHash,
                                          UtcInstant lastReadAt,
                                          Option<UtcInstant> observedAt,
                                          Option<UtcInstant> artifactEndedAt) {
        return waitSubject(subject, outcome, verdict, recordHash, lastReadAt, observedAt, artifactEndedAt, Option.none());
    }

    /// A subject whose ticket was re-booked once (#538): `rebookedAs` is the id of the re-book whose seal the subject reads.
    public static WaitSubject waitSubject(String subject,
                                          WaitOutcome outcome,
                                          Option<Verdict> verdict,
                                          Option<String> recordHash,
                                          UtcInstant lastReadAt,
                                          Option<UtcInstant> observedAt,
                                          Option<UtcInstant> artifactEndedAt,
                                          Option<String> rebookedAs) {
        return new WaitSubject(subject,
                               outcome,
                               ExitCodes.exitCode(outcome),
                               verdict,
                               recordHash,
                               lastReadAt,
                               observedAt,
                               artifactEndedAt,
                               rebookedAs);
    }

    private static Result<WaitOutcome> agreeing(WaitOutcome outcome, int code) {
        return Verify.ensure(outcome, Verify.Is::notNull, CODE_DISAGREES).filter(CODE_DISAGREES,
                                                                                 found -> ExitCodes.exitCode(found) == code);
    }

    /// True when a ticket subject reads `RUNNING(host-silent: c)` (IB5).
    public boolean hostSilent() {
        return verdict.map(found -> found instanceof Verdict.Running)
                      .or(false);
    }
}
