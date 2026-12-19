package org.pragmatica.temper.v2.controller;

import java.util.Comparator;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.DedupKey;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// VR8: a submit with key (repo, sha, normalised spec incl. the host pin #493, agent version) hits only an `INGESTED` ticket whose verdict is
/// `PASSED`, or a `RUNNING` ticket with the same key that is not host-silent (IB5's dedup row, `HostSilence.ticketSilence`).
/// A submit with no key (`--fresh`, `--repeat`, `mutate`, `exec`: `Spec.dedupKey` is empty) never dedups. A hit is loud: the
/// submit answers `dedup-of <id>` (`DedupOf.text`), never a new id.
/// MARKED GUESSES: a `PASSED` record is preferred over a running ticket, and among equals the latest submitted wins;
/// `WAITING` and `OFFERED` tickets are not targets (VR8 names only a record and a running ticket).
public sealed interface Dedup {
    /// A row the Tickets slice offers as a target, with its verdict computed on read (VR1) when it has a record.
    record Candidate(Ticket ticket, Option<Verdict> verdict) {
        public static Candidate candidate(Ticket ticket, Option<Verdict> verdict) {
            return new Candidate(ticket, verdict);
        }
    }

    /// The submit's answer on a hit.
    record DedupOf(TicketId of) {
        public static DedupOf dedupOf(TicketId of) {
            return new DedupOf(of);
        }

        public String text() {
            return "dedup-of " + of.text();
        }
    }

    static Option<DedupOf> target(Option<DedupKey> key, List<Candidate> candidates, Fleet fleet, ReadClock clock) {
        return key.flatMap(present -> hit(present, candidates, fleet, clock))
                  .map(DedupOf::dedupOf);
    }

    private static Option<TicketId> hit(DedupKey key, List<Candidate> candidates, Fleet fleet, ReadClock clock) {
        return latest(candidates.stream()
                                .filter(candidate -> sameKey(candidate, key))
                                .filter(Dedup::passedRecord)
                                .toList()).orElse(() -> latest(candidates.stream()
                                                                         .filter(candidate -> sameKey(candidate, key))
                                                                         .filter(candidate -> liveRunning(candidate,
                                                                                                          fleet,
                                                                                                          clock))
                                                                         .toList()));
    }

    private static boolean sameKey(Candidate candidate, DedupKey key) {
        return candidate.ticket()
                        .submission()
                        .dedupKey()
                        .filter(key::equals)
                        .isPresent();
    }

    private static boolean passedRecord(Candidate candidate) {
        return candidate.ticket()
                        .state() instanceof Ingested && candidate.verdict()
                                                                 .filter(verdict -> verdict instanceof Verdict.Passed)
                                                                 .isPresent();
    }

    private static boolean liveRunning(Candidate candidate, Fleet fleet, ReadClock clock) {
        return candidate.ticket()
                        .state() instanceof Running
               && !candidate.ticket()
                            .overdue(clock)
               && HostSilence.ticketSilence(candidate.ticket(),
                                            fleet,
                                            clock)
                             .isEmpty();
    }

    private static Option<TicketId> latest(List<Candidate> hits) {
        return Option.from(hits.stream()
                               .max(Comparator.comparing(candidate -> candidate.ticket()
                                                                               .submission()
                                                                               .submittedAt()
                                                                               .value()))
                               .map(candidate -> candidate.ticket()
                                                          .id()));
    }

    record unused() implements Dedup {}
}
