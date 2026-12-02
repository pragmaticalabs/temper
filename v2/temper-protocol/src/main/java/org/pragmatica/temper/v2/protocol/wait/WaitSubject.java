package org.pragmatica.temper.v2.protocol.wait;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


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
                          Option<UtcInstant> artifactEndedAt) {
    public static WaitSubject waitSubject(String subject,
                                          WaitOutcome outcome,
                                          Option<Verdict> verdict,
                                          Option<String> recordHash,
                                          UtcInstant lastReadAt,
                                          Option<UtcInstant> observedAt,
                                          Option<UtcInstant> artifactEndedAt) {
        return new WaitSubject(subject,
                               outcome,
                               ExitCodes.exitCode(outcome),
                               verdict,
                               recordHash,
                               lastReadAt,
                               observedAt,
                               artifactEndedAt);
    }

    /// True when a ticket subject reads `RUNNING(host-silent: c)` (IB5).
    public boolean hostSilent() {
        return verdict.map(found -> found instanceof Verdict.Running)
                      .or(false);
    }
}
