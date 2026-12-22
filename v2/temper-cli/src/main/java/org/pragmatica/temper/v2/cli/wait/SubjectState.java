package org.pragmatica.temper.v2.cli.wait;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitEnd;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;
import org.pragmatica.temper.v2.protocol.wait.WaitSubject;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// What the wait knows of one ticket between polls. A subject is terminal once a read served a verdict that is not `RUNNING(...)`
/// (G8): its outcome is the protocol's own table for that verdict and it is never read again. `failures` counts the consecutive
/// failed reads; a success resets it, and a failed read changes nothing else (it is never a verdict).
public record SubjectState(String ticketId,
                           int failures,
                           Option<WaitEnd> halted,
                           UtcInstant lastReadAt,
                           Option<Verdict> verdict,
                           Option<String> recordHash,
                           Option<UtcInstant> observedAt,
                           Option<UtcInstant> artifactEndedAt,
                           Option<String> rebookedAs) {
    public static SubjectState subjectState(String ticketId, UtcInstant started) {
        return new SubjectState(ticketId, 0, none(), started, none(), none(), none(), none(), none());
    }

    public boolean terminal() {
        return observedAt.isPresent();
    }

    public SubjectState failed() {
        return new SubjectState(ticketId,
                                failures + 1,
                                none(),
                                lastReadAt,
                                verdict,
                                recordHash,
                                observedAt,
                                artifactEndedAt,
                                rebookedAs);
    }

    /// The read of this subject failed in a way that cannot heal (an unknown verdict or version 32 (G11), a missing route 30, a
    /// refused key 31): the wait ends at once with `end`.
    public SubjectState halted(WaitEnd end) {
        return new SubjectState(ticketId,
                                failures,
                                some(end),
                                lastReadAt,
                                verdict,
                                recordHash,
                                observedAt,
                                artifactEndedAt,
                                rebookedAs);
    }

    /// One successful read at `at`: the served verdict and record hash replace the old ones; the first terminal one fixes the
    /// observation and the record's end.
    public SubjectState read(TicketReading reading, UtcInstant at) {
        if (reading.unreadable()) {
            return unreadable(at);
        }

        var seen = reading.verdict();
        var ended = seen.map(SubjectState::isTerminal).or(false);

        return new SubjectState(ticketId,
                                0,
                                none(),
                                at,
                                seen.isPresent()
                                ? seen
                                : verdict,
                                reading.recordHash(),
                                ended
                                ? some(at)
                                : none(),
                                ended
                                ? reading.endedAt()
                                : none(),
                                reading.rebookedAs().isPresent()
                                ? reading.rebookedAs()
                                : rebookedAs);
    }

    /// Terminal with no verdict, the one way to be so (#556): what an earlier read saw is dropped, so it can never read as passed.
    private SubjectState unreadable(UtcInstant at) {
        return new SubjectState(ticketId, 0, none(), at, none(), none(), some(at), none(), rebookedAs);
    }

    public String subject() {
        return "ticket:" + ticketId;
    }

    /// The subject in the result: a terminal one by its verdict; an unfinished one by `unfinished` (what the end of the wait
    /// makes of a subject that never read terminal, G9).
    public WaitSubject subjectIn(WaitOutcome unfinished) {
        var outcome = verdict.filter(SubjectState::isTerminal)
                             .map(ExitCodes::outcomeOf)
                             .or(terminal()
                                 ? WaitOutcome.INCOMPLETE
                                 : unfinished);

        return WaitSubject.waitSubject(subject(),
                                       outcome,
                                       verdict,
                                       recordHash,
                                       lastReadAt,
                                       observedAt,
                                       artifactEndedAt,
                                       rebookedAs);
    }

    public boolean hostSilent() {
        return ! terminal() && verdict.map(found -> found instanceof Verdict.Running)
                                      .or(false);
    }

    public static List<SubjectState> initial(List<String> ticketIds, UtcInstant started) {
        return ticketIds.stream()
                        .map(id -> subjectState(id, started))
                        .toList();
    }

    private static boolean isTerminal(Verdict verdict) {
        return ! (verdict instanceof Verdict.Running);
    }
}
