package org.pragmatica.temper.v2.controller;

import java.time.Duration;
import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Accepted;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Refused;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.StoredSeal;
import org.pragmatica.temper.v2.protocol.verdict.StoredVerdict;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

/// Test fixtures of the controller core: one instant `T0`, hosts that polled, submissions of one plain build, polls with the
/// fields the core reads. Budgets, `free` and `H_nominal` are plain numbers in one unit (the agent's).
final class Fixtures {
    static final UtcInstant T0 = UtcInstant.fromWire("2026-12-03T10:00:00Z");
    static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    static final long GIB = 1L << 30;

    private Fixtures() {}

    static UtcInstant at(long secondsAfterT0) {
        return UtcInstant.fromWire(T0.value()
                                     .plusSeconds(secondsAfterT0)
                                     .toString());
    }

    static ReadClock clock(long startedAfterT0, long nowAfterT0) {
        return ReadClock.readClock(at(startedAfterT0), at(nowAfterT0));
    }

    /// A controller seal as the rows store it (C-445-1): the verdict with the current rules version and the cause the test names. The cause is spelled by each test, not derived, so a change of the cause table fails the test.
    static Sealed sealedWith(Verdict verdict, UtcInstant at, TicketCause cause) {
        return Sealed.sealed(verdict,
                             at,
                             Option.some(StoredSeal.storedSeal(StoredVerdict.storedVerdict(verdict, VerdictRules.VERDICT_RULES_VERSION), cause)));
    }

    static TicketId id(String text) {
        return TicketId.fromWire(text);
    }

    static HostName host(String name) {
        return HostName.hostName(name)
                       .unwrap();
    }

    static Spec spec(int repeat, boolean exclusive) {
        return spec(repeat, exclusive, Option.none());
    }

    static Spec spec(int repeat, boolean exclusive, Option<Integer> runDeadlineSeconds) {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper",
                                          SHA,
                                          "build",
                                          List.of("verify"),
                                          List.of(),
                                          List.of(),
                                          Option.none(),
                                          repeat,
                                          false,
                                          List.of(),
                                          exclusive,
                                          "host",
                                          runDeadlineSeconds),
                          64 * GIB)
                   .unwrap();
    }

    static Submission submission(String id, int priority, long budget, long submittedAfterT0, long deadlineAfterT0) {
        return submission(id, spec(1, false), priority, budget, submittedAfterT0, deadlineAfterT0, Option.none());
    }

    static Submission submission(String id,
                                 Spec spec,
                                 int priority,
                                 long budget,
                                 long submittedAfterT0,
                                 long deadlineAfterT0,
                                 Option<HostName> pin) {
        return Submission.submission(id(id),
                                     spec,
                                     priority,
                                     at(submittedAfterT0),
                                     at(deadlineAfterT0),
                                     budget,
                                     pin,
                                     "source-sha256",
                                     spec.dedupKey("v1"));
    }

    static Ticket waiting(String id, int priority, long budget) {
        return Ticket.waiting(submission(id, priority, budget, 0, 3600));
    }

    static Ticket offered(String id, String host, long epoch, long seq, long offeredAfterT0) {
        return Ticket.ticket(submission(id, 0, 1, 0, 3600), seq, Offered.offered(host(host), epoch, seq, at(offeredAfterT0)));
    }

    static Ticket running(String id, String host, long epoch) {
        return offered(id, host, epoch, 1, 0).accepted(host(host), epoch, 1, at(0));
    }

    static Report report(long h, long free) {
        return Report.report(h, free, List.of(), List.of());
    }

    /// An ACTIVE host on `epoch` that polled at `lastPollAfterT0`, reporting `free` of `h`.
    static Host active(String name, long hNominal, long epoch, long lastPollAfterT0, long h, long free) {
        return Host.host(host(name),
                         HostState.ACTIVE,
                         hNominal,
                         Option.some(epoch),
                         Option.some(at(lastPollAfterT0)),
                         Option.none(),
                         Option.some(report(h, free)));
    }

    static Host active(String name, long hNominal, long epoch, long lastPollAfterT0) {
        return active(name, hNominal, epoch, lastPollAfterT0, hNominal, hNominal);
    }

    /// `host` whose latest poll named agent `version`.
    static Host running(Host host, String version) {
        return host.withAgentVersion(version);
    }

    static Host inState(Host host, HostState state) {
        return Host.host(host.name(), state, host.hNominal(), host.epoch(), host.lastPoll(), host.tunnel(), host.report());
    }

    static PollBody poll(long epoch, long h, long free, List<Accepted> accepted, List<TicketId> held, List<Refused> refused, List<TicketId> unknown) {
        return poll("v1", epoch, h, free, accepted, held, refused, unknown);
    }

    /// A poll of an agent that runs `version`.
    static PollBody poll(String version,
                         long epoch,
                         long h,
                         long free,
                         List<Accepted> accepted,
                         List<TicketId> held,
                         List<Refused> refused,
                         List<TicketId> unknown) {
        return new PollBody(epoch,
                            version,
                            "terms",
                            h,
                            free,
                            0,
                            100 * GIB,
                            0,
                            Partitions.partitions(1, 1, 1),
                            accepted,
                            held,
                            refused,
                            unknown,
                            List.of(),
                            List.of());
    }

    static PollBody emptyPoll(long epoch, long h, long free) {
        return poll(epoch, h, free, List.of(), List.of(), List.of(), List.of());
    }

    static PollBody holding(long epoch, TicketId... held) {
        return poll(epoch, 10, 10, List.of(), List.of(held), List.of(), List.of());
    }

    /// The cause of a result that must have failed.
    static <T> Cause failureOf(Result<T> result) {
        return result.fold(cause -> cause,
                           _ -> {
                               throw new AssertionError("expected a failure");
                           });
    }

    static Duration seconds(long seconds) {
        return Duration.ofSeconds(seconds);
    }
}
