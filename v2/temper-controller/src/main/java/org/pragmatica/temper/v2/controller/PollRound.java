package org.pragmatica.temper.v2.controller;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Accepted;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Refused;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// One `POST /agent/v1/poll` in its transaction, in the order the Agents slice must keep: the host side (`410` for a retired
/// host, a new epoch for a `NEW` one); the lazy rows on every row read; this poll's `accepted[]` (the CAS), `refused[]` and
/// `unknown[]` from the caller's epoch; the statement of every reported id; the host's poll fields; then the offers, over the
/// rows as this poll left them (so an offer the CAS just turned `RUNNING` is never offered again).
/// `rows` are every row the transaction read: the reported ids' rows, the rows `RUNNING` on the caller's epoch, and the queue
/// (`WAITING` and `OFFERED`), one row per id. `changed` are the rows it writes.
/// MARKED GUESS: the caller's epoch is the poll's own, or the one this poll issued; a poll whose epoch is not the host's live
/// one is answered from its rows as any other (its CAS fails, its ids are revoked), and its offers carry the live epoch.
public sealed interface PollRound {
    /// The transaction's result.
    sealed interface Outcome {}

    /// `410`: nothing else is read or written.
    record Gone(Host host) implements Outcome {
        public static Gone gone(Host host) {
            return new Gone(host);
        }
    }

    /// The answer's parts: `issued` is the answer's `epoch` when this poll issued one.
    record Answered(Host host, Option<Long> issued, List<Ticket> changed, Statement statement, Admission admission) implements Outcome {
        public static Answered answered(Host host,
                                        Option<Long> issued,
                                        List<Ticket> changed,
                                        Statement statement,
                                        Admission admission) {
            return new Answered(host, issued, List.copyOf(changed), statement, admission);
        }
    }

    static Outcome round(Host host, PollBody poll, List<Ticket> rows, Fleet fleet, ReadClock clock) {
        return round(host, poll, rows, fleet, clock, 0, List.of());
    }

    /// `withheld` is memory of the polling host that the poll's `free` does not yet count and that no row in `rows` shows (an offer the
    /// controller cannot read, #556): this round offers out of `free - withheld`, and no `--exclusive` ticket when it is above 0. The host's
    /// stored report keeps the poll's own `free`. `elsewhere` are the `RUNNING` rows of the other hosts, for the walk alone: this poll does not lock them, so no rule
    /// that could change a row sees them.
    static Outcome round(Host host,
                         PollBody poll,
                         List<Ticket> rows,
                         Fleet fleet,
                         ReadClock clock,
                         long withheld,
                         List<Ticket> elsewhere) {
        return switch (host.polled()) {
            case HostPoll.Gone gone -> Gone.gone(gone.host());
            case HostPoll.Admitted admitted -> answered(admitted, poll, rows, fleet, clock, withheld, elsewhere);
        };
    }

    private static Outcome answered(HostPoll.Admitted admitted,
                                    PollBody poll,
                                    List<Ticket> rows,
                                    Fleet fleet,
                                    ReadClock clock,
                                    long withheld,
                                    List<Ticket> elsewhere) {
        var name = admitted.host().name();
        var epoch = admitted.issued().or(poll.epoch());
        var seen = fleet.with(admitted.host().asPolled(poll));
        var reported = rows.stream().map(row -> reportApplied(row, poll, name, epoch, seen, clock)).toList();
        var statement = Statement.stated(name, epoch, acceptedIds(poll), poll.held(), reported, reported);
        var host = admitted.host().reported(poll, statement, clock.now());

        return admitted(host, admitted.issued(), rows, reported, statement, fleet, clock, withheld, elsewhere);
    }

    private static Outcome admitted(Host host,
                                    Option<Long> issued,
                                    List<Ticket> read,
                                    List<Ticket> reported,
                                    Statement statement,
                                    Fleet fleet,
                                    ReadClock clock,
                                    long withheld,
                                    List<Ticket> elsewhere) {
        var queue = reported.stream()
                            .filter(row -> row.isWaiting() || row.state() instanceof Offered || runningOn(row, host));
        var admission = Admission.offers(Stream.concat(queue, elsewhere.stream()).toList(),
                                         fleet.with(host),
                                         host.name(),
                                         clock,
                                         withheld);
        var after = reported.stream().map(row -> offeredRow(row, admission)).toList();

        return Answered.answered(reserving(host, admission, clock),
                                 issued,
                                 changedRows(read, after),
                                 statement,
                                 admission);
    }

    /// The polling host's `RUNNING` rows go to the walk with the queue: the backfill's shadow (C-AD4-1) reads them, in the same transaction.
    private static boolean runningOn(Ticket row, Host host) {
        return row.state() instanceof Running running && running.host()
                                                                .equals(host.name());
    }

    /// A poll of `host` in which a reservation holds it: the report keeps the time; the first poll after that finds it lifted and keeps its own time instead,
    /// so tickets behind the reservation are eligible from the poll that observes the lift (C-V277-R2).
    private static Host reserving(Host host, Admission admission, ReadClock clock) {
        return admission.reservation()
                        .filter(held -> held.host()
                                            .equals(host.name()))
                        .isPresent()
               ? host.reserved(clock.now())
               : host.unreserved(clock.now());
    }

    /// `seen` is the fleet as this poll leaves the polling host (with the agent version the poll names): a refusal is judged against the versions the hosts run now (C-352b).
    private static Ticket reportApplied(Ticket row,
                                        PollBody poll,
                                        HostName host,
                                        long epoch,
                                        Fleet seen,
                                        ReadClock clock) {
        return unknownApplied(refusalApplied(casApplied(row.firstSeenOn(host, epoch, clock.now()).lapsed(clock),
                                                        poll.accepted(),
                                                        host,
                                                        epoch,
                                                        clock.now()),
                                             poll.refused(),
                                             poll.agentVersion(),
                                             host,
                                             epoch,
                                             clock).sealedWhenRefusedByAll(seen, clock.now()),
                              poll.unknown(),
                              host,
                              epoch,
                              clock);
    }

    private static Ticket casApplied(Ticket row, List<Accepted> accepted, HostName host, long epoch, UtcInstant at) {
        return accepted.stream()
                       .filter(entry -> entry.id()
                                             .equals(row.id()))
                       .reduce(row,
                               (current, entry) -> current.accepted(host,
                                                                    epoch,
                                                                    entry.seq(),
                                                                    at),
                               (left, right) -> right);
    }

    private static Ticket refusalApplied(Ticket row,
                                         List<Refused> refused,
                                         String version,
                                         HostName host,
                                         long epoch,
                                         ReadClock clock) {
        return refused.stream()
                      .filter(entry -> entry.id()
                                            .equals(row.id()))
                      .reduce(row,
                              (current, entry) -> current.refusedBy(host,
                                                                    epoch,
                                                                    entry.reason(),
                                                                    version,
                                                                    clock.now()),
                              (left, right) -> right);
    }

    private static Ticket unknownApplied(Ticket row,
                                         List<TicketId> unknown,
                                         HostName host,
                                         long epoch,
                                         ReadClock clock) {
        return unknown.contains(row.id())
               ? row.unknownTo(host, epoch, clock.now())
               : row;
    }

    private static List<TicketId> acceptedIds(PollBody poll) {
        return poll.accepted()
                   .stream()
                   .map(Accepted::id)
                   .toList();
    }

    private static Ticket offeredRow(Ticket row, Admission admission) {
        return Option.from(admission.changed().stream().filter(changed -> changed.id()
                                                                                 .equals(row.id())).findFirst()).or(row);
    }

    private static List<Ticket> changedRows(List<Ticket> before, List<Ticket> after) {
        var unchanged = Set.copyOf(before);

        return after.stream()
                    .filter(row -> !unchanged.contains(row))
                    .toList();
    }

    record unused() implements PollRound {}
}
