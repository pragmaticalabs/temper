package org.pragmatica.temper.v2.protocol;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;
import org.pragmatica.temper.v2.protocol.wait.WaitSubject;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;

/// Test fixture: wait subjects.
final class Subjects {
    static final UtcInstant READ = UtcInstant.utcInstant("2026-12-02T10:05:00Z").unwrap();
    static final UtcInstant ENDED = UtcInstant.utcInstant("2026-12-02T10:04:30Z").unwrap();

    static WaitSubject terminal(String name, WaitOutcome outcome) {
        return WaitSubject.waitSubject(name, outcome, none(), none(), READ, some(READ), some(ENDED));
    }

    static WaitSubject ticket(String id, WaitOutcome outcome, Verdict verdict) {
        return WaitSubject.waitSubject("ticket:" + id, outcome, some(verdict), some("sha256:abc"), READ, some(READ), some(ENDED));
    }

    static WaitSubject unfinished(String name, Option<Verdict> verdict) {
        return WaitSubject.waitSubject(name, WaitOutcome.DEADLINE, verdict, none(), READ, none(), none());
    }
}
