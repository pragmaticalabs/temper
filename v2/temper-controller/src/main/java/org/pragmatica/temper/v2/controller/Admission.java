package org.pragmatica.temper.v2.controller;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.ControllerError.BudgetExceedsFleet;
import org.pragmatica.temper.v2.controller.ControllerError.BudgetExceedsHost;
import org.pragmatica.temper.v2.controller.ControllerError.HostCannotRunKind;
import org.pragmatica.temper.v2.controller.ControllerError.HostLacksRepository;
import org.pragmatica.temper.v2.controller.ControllerError.NoHostHoldsRepository;
import org.pragmatica.temper.v2.controller.ControllerError.NoHostRunsKind;
import org.pragmatica.temper.v2.controller.ControllerError.PinnedHostUnknown;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.JobKind;


/// AD3-AD4 and AD8: `offers(queue, hosts, poll) -> offers`, called by the Agents slice in the poll's transaction, and the
/// submit's guard (F14). Pure: the caller reads the rows and writes `changed`.
///
/// The order (AD4): priority descending, then submit time. Each poll first applies the lazy rows to the whole queue (an offer
/// older than `K` returns to `WAITING`, a `WAITING` ticket past its deadline seals `EXPIRED`; IB3, AD8), then walks the
/// `WAITING` tickets in order:
/// - a ticket that fits the polling host's `free` (less what this poll and the host's open offers already hold) is offered
///   there; `--exclusive` fits only a host whose job book is empty and that holds no open offer;
/// - the first ticket that fits no offerable host's `free` reserves the offerable host with the most `free` among those whose
///   `H_nominal >= b`; on the reserved host the walk then offers only a backfill (C-AD4-1, EASY backfill with a shadow bound), below;
/// - a ticket with no such host reserves nothing (F14): it waits, raises `budget-exceeds-fleet` when no ACTIVE host has
///   `H_nominal >= b` (`Alarms`), and expires at its deadline.
///
/// Backfill (C-AD4-1, amendment 2): a ticket `t` behind the head, on the polling host the head reserves, is offered when `t` fits (the exclusive
/// rule as for any offer) and the head still does not fit the host (true by construction: the head reserved it because it did not),
/// and either `t`'s end <= shadow, or `t` may outlive the shadow because
/// `free + (bookings ended by shadow) - t.b >= head.b` (not for an exclusive `t` or head: that needs an empty book).
/// Every end, of `t` and of the rows alike, is `endOf(accept, run_deadline)` = accept + `SealBound.PREPARE` + run deadline + MARGIN (the agent books from the
/// accept and `RuntimeMaxSec` counts from the unit's start, up to PREPARE later; `Ticket#runBound` is shared with the controller's backstop). The accept of `t` is
/// now + `OFFER_LIFETIME`; of a `RUNNING` row its `since` (empty counts as now); of an open offer its `at` + `OFFER_LIFETIME`. Every such bound is an overestimate,
/// which only moves the shadow later and is sound under the guarantee below.
/// `shadow` is the earliest end over the host's `RUNNING` rows and open offers by which the head fits: the host's `free` plus the budgets of the rows ended by then reach `head.b`
/// (an exclusive head: every row ended).
///
/// The guarantee is the one EASY earns: the head starts no later than the shadow computed from the rows' bounds at each backfill. It is not a
/// promise relative to a world without backfill: that comparison holds only when every row runs to its bound, since a row that ends early
/// starts the head early without backfill, while a backfilled `t` still holds its budget until its own end.
/// MARGIN is 60 s, for clock skew between controller and agent.
///
/// Offerable hosts are ACTIVE, with a live epoch, not `STALE` and with no unreadable OOM window (IB5's reservation row, `HostSilence.offerable`).
/// MARKED GUESSES: "the head of the highest class that fits no host" is read as the first such ticket in the order, and a
/// head with no reservable host passes the reservation on to the next one; the polling host is "the first host where it fits"
/// for the tickets it fits (offers are made only to the caller of a poll); `free` and `b` are one unit (the agent's); a row with no
/// run deadline (the agent refuses such a spec, so only a candidate or a stale row) has no known end: it never releases its budget,
/// and a candidate without one is never backfilled; no known end that fits the head leaves the shadow unknown and nothing is backfilled.
/// Why the no-run-deadline guess is safe (CTO): the shadow is computed assuming that row never releases its budget. Its real release can only
/// add free memory, so at the computed shadow the real free memory is at least what was assumed and the head still fits; the guarantee (the head
/// starts no later than the shadow from the bounds) holds. Such a row can widen backfill (a later shadow admits more); it cannot break the bound.
/// The bookings include this poll's own earlier offers, which leaves the shadow where it was. Corrects the C-AD4-1 text (lead accepted): the shadow is
/// the earliest end by which the head fits, not the latest end of all rows (with a long-running small job the latest end is after the head
/// could start), and the room check uses the reported `free` instead of `H_nominal` less the bookings (the same when the agent's book is
/// the host's only use, stricter when it is not).
public record Admission(List<Ticket> changed, List<Offer> offers, Option<Reservation> reservation) {
    /// C-AD4-1: clock skew between controller and agent.
    static final Duration MARGIN = Duration.ofSeconds(60);
    /// At most this many jobs per host (temper#576): RUNNING rows, open offers and this poll's offers together. A host at the cap is offered nothing.
    static final int MAX_JOBS_PER_HOST = 5;

    /// The one end-time function (C-AD4-1 amendment 3), for running rows and candidates alike: the controller's backstop bound from the accept
    /// (`Ticket#runBound`: `SealBound.PREPARE` + run deadline) plus the skew `MARGIN`. Every bound it gives is an overestimate (the unit starts at most
    /// `PREPARE` after the accept and an early finish ends sooner), which only moves the shadow later and is sound under the EASY guarantee.
    static Instant endOf(Instant accept, long runDeadlineSeconds) {
        return accept.plus(Ticket.runBound(runDeadlineSeconds))
                     .plus(MARGIN);
    }

    private static final Comparator<Ticket> ORDER = Comparator.comparing((Ticket ticket) -> ticket.submission()
                                                                                                  .priority(),
                                                                         Comparator.reverseOrder())
                                                              .thenComparing(ticket -> ticket.submission()
                                                                                             .submittedAt()
                                                                                             .value())
                                                              .thenComparing(ticket -> ticket.id()
                                                                                             .text());

    public static Admission admission(List<Ticket> changed, List<Offer> offers, Option<Reservation> reservation) {
        return new Admission(List.copyOf(changed), List.copyOf(offers), reservation);
    }

    /// AD4's reservation: `head` holds `host` until it runs.
    public record Reservation(TicketId head, HostName host) {
        public static Reservation reservation(TicketId head, HostName host) {
            return new Reservation(head, host);
        }
    }

    /// `queue` is every `WAITING` and `OFFERED` row and the `RUNNING` rows of `polling` (the backfill's shadow); `polling` the host whose poll this is, already `reported` in `fleet`.
    /// `changed` are the rows this poll writes: the lapsed ones and the new offers.
    public static Admission offers(List<Ticket> queue, Fleet fleet, HostName polling, ReadClock clock) {
        return offers(queue, fleet, polling, clock, 0);
    }

    /// [#offers] with `withheld` memory of `polling` that no row of `queue` shows (#556): the walk starts from that much less and, when it is
    /// above 0, offers no `--exclusive` ticket there.
    static Admission offers(List<Ticket> queue, Fleet fleet, HostName polling, ReadClock clock, long withheld) {
        var lapsed = queue.stream().map(ticket -> ticket.lapsed(clock)).toList();
        var walk = walked(lapsed, Field.field(fleet, polling, lapsed, clock), withheld);
        var after = lapsed.stream().map(ticket -> walk.offeredRow(ticket)).toList();

        return admission(changedRows(queue, after), walk.offers(), walk.reservation());
    }

    /// F14, the submit's guard: `b <= H_nominal(h)` when pinned, else `b <= max H_nominal` over the ACTIVE hosts (`ACTIVE`
    /// excludes `DRAINING`). #550: before it, a kind that no such host has reported is refused by name. #565: so is a repository that every host that is not RETIRED (the pinned one, when pinned) reports no mirror of. The spec's own `b <= 0.75 MemTotal` is `Spec.parse`'s (VR4).
    public static Result<Submission> admissible(Submission submission, Fleet fleet) {
        return submission.pin()
                         .map(pin -> pinnedAdmissible(submission, pin, fleet))
                         .or(() -> fleetAdmissible(submission, fleet));
    }

    /// `budget-exceeds-fleet` (AD4, §9): no ACTIVE host (the pinned one, when pinned) that runs the ticket's kind has `H_nominal >= b`. #550: the kind counts here too,
    /// since a ticket that fits only a host that cannot run it would wait to its deadline with no alarm. #565: so does the mirror, unless no such host holds the
    /// repository: then the memory is not what the ticket waits for, and it is judged as if the mirror were there.
    public static boolean exceedsFleet(Ticket ticket, Fleet fleet) {
        var asked = asked(ticket, fleet);
        var fitting = asked.stream().filter(host -> host.builds(ticket.submission().spec())).toList();

        return (fitting.isEmpty()
                ? asked
                : fitting).stream()
                          .noneMatch(host -> host.hNominal() >= ticket.submission()
                                                                      .budget());
    }

    /// `no-host-runs-kind` (#550): a kind that is announced and that no ACTIVE host (the pinned one, when pinned) has reported. More memory anywhere would not start the ticket.
    public static boolean noHostRunsKind(Ticket ticket, Fleet fleet) {
        var kind = ticket.submission().spec().kind();

        return kind.announced() && fleet.hosts()
                                        .stream()
                                        .filter(host -> host.state() == HostState.ACTIVE)
                                        .filter(host -> !ticket.submission()
                                                               .pinnedElsewhere(host.name()))
                                        .noneMatch(host -> host.runs(kind));
    }

    /// `no-host-holds-repository` (#565): ACTIVE hosts (the pinned one, when pinned) run the ticket's kind and none of them has a mirror of its repository. A host that
    /// names no mirrors counts as having it, and with no such host at all the repository is not what the ticket waits for.
    public static boolean noHostHoldsRepository(Ticket ticket, Fleet fleet) {
        var asked = asked(ticket, fleet);

        return ! asked.isEmpty() && asked.stream()
                                         .noneMatch(host -> host.holds(ticket.submission().spec().repo()));
    }

    /// The ACTIVE hosts (the pinned one, when pinned) that run the ticket's kind.
    private static List<Host> asked(Ticket ticket, Fleet fleet) {
        return fleet.hosts()
                    .stream()
                    .filter(host -> host.state() == HostState.ACTIVE)
                    .filter(host -> !ticket.submission()
                                           .pinnedElsewhere(host.name()))
                    .filter(host -> host.runs(ticket.submission().spec().kind()))
                    .toList();
    }

    private static Result<Submission> pinnedAdmissible(Submission submission, HostName pin, Fleet fleet) {
        return fleet.host(pin)
                    .toResult(PinnedHostUnknown.pinnedHostUnknown(pin))
                    .filter(HostCannotRunKind.hostCannotRunKind(pin,
                                                                submission.spec().kind()),
                            host -> host.runs(submission.spec().kind()))
                    .filter(HostLacksRepository.hostLacksRepository(pin,
                                                                    submission.spec().repo(),
                                                                    pinned(pin, fleet).mirrored()),
                            _ -> !pinned(pin, fleet).lacks(submission.spec().repo()))
                    .filter(BudgetExceedsHost.budgetExceedsHost(pin,
                                                                submission.budget()),
                            host -> host.hNominal() >= submission.budget())
                    .map(_ -> submission);
    }

    /// The fleet as a ticket pinned to `pin` sees it.
    private static Fleet pinned(HostName pin, Fleet fleet) {
        return Fleet.fleet(fleet.host(pin).stream().toList());
    }

    private static Result<Submission> fleetAdmissible(Submission submission, Fleet fleet) {
        return Result.success(submission)
                     .filter(NoHostRunsKind.noHostRunsKind(submission.spec().kind()),
                             _ -> someHostRuns(submission.spec().kind(),
                                               fleet))
                     .filter(NoHostHoldsRepository.noHostHoldsRepository(submission.spec().repo(),
                                                                         fleet.mirrored()),
                             _ -> !fleet.lacks(submission.spec().repo()))
                     .filter(BudgetExceedsFleet.budgetExceedsFleet(submission.budget()),
                             _ -> !exceedsFleet(Ticket.waiting(submission),
                                                fleet));
    }

    /// Whether an ACTIVE host runs `kind` (#550). A kind that is not announced needs no host here, so a submit to a fleet with no ACTIVE host is refused as it was.
    private static boolean someHostRuns(JobKind kind, Fleet fleet) {
        return ! kind.announced() || fleet.hosts()
                                          .stream()
                                          .filter(host -> host.state() == HostState.ACTIVE)
                                          .anyMatch(host -> host.runs(kind));
    }

    private static Walk walked(List<Ticket> lapsed, Field field, long withheld) {
        return lapsed.stream()
                     .filter(Ticket::isWaiting)
                     .sorted(ORDER)
                     .reduce(Walk.start(field, withheld),
                             Walk::step,
                             (left, right) -> right);
    }

    private static List<Ticket> changedRows(List<Ticket> before, List<Ticket> after) {
        var unchanged = Set.copyOf(before);

        return after.stream()
                    .filter(row -> !unchanged.contains(row))
                    .toList();
    }

    /// What one poll's walk reads and does not change: the polling host when it is offerable, the offerable hosts, and the
    /// open offers (the agent's `free` does not count an offer until it is accepted).
    record Field(Option<Host> polling,
                 List<Host> offerable,
                 List<Ticket> openOffers,
                 List<Ticket> rows,
                 ReadClock clock) {
        static Field field(Fleet fleet, HostName polling, List<Ticket> lapsed, ReadClock clock) {
            var offerable = fleet.hosts()
                                 .stream()
                                 .filter(host -> HostSilence.offerable(host, clock))
                                 .filter(host -> host.report()
                                                     .isPresent())
                                 .toList();

            return new Field(Option.from(offerable.stream().filter(host -> host.name()
                                                                               .equals(polling)).findFirst()),
                             offerable,
                             lapsed.stream().filter(ticket -> ticket.state() instanceof Offered).toList(),
                             lapsed,
                             clock);
        }

        long free(Host host) {
            return host.report()
                       .map(Report::free)
                       .or(0L) - openOffersOn(host).mapToLong(ticket -> ticket.submission()
                                                                              .budget())
                                             .sum();
        }

        boolean bookEmpty(Host host) {
            return host.report()
                       .filter(Report::bookEmpty)
                       .isPresent() && openOffersOn(host).findAny()
                                                   .isEmpty();
        }

        /// #538: a re-book prefers any host but the one it ran on: that host is skipped while another offerable host could take the ticket, never when it is the only one.
        boolean softAvoided(Ticket ticket, Host host) {
            return ticket.submission()
                         .avoids(host.name())
                   && offerable.stream()
                               .anyMatch(other -> !other.name()
                                                        .equals(host.name())
                                                  && !ticket.submission()
                                                            .pinnedElsewhere(other.name())
                                                  && ticket.runnableOn(other)
                                                  && hasPlace(other, 0)
                                                  && other.hNominal() >= ticket.submission()
                                                                               .budget());
        }

        boolean fitsOther(Ticket ticket, Host host) {
            return ! ticket.submission()
                           .pinnedElsewhere(host.name()) && !softAvoided(ticket, host) && ticket.runnableOn(host) && hasPlace(host,
                                                                                                                              0) && (ticket.submission()
                                                                                                                                           .exclusive()
                                                                                                                                     ? bookEmpty(host)
                                                                                                                                     : ticket.submission()
                                                                                                                                             .budget() <= free(host));
        }

        Option<Host> reservable(Ticket ticket) {
            return Option.from(offerable.stream()
                                        .filter(host -> !ticket.submission()
                                                               .pinnedElsewhere(host.name()))
                                        .filter(host -> ticket.runnableOn(host))
                                        .filter(host -> !softAvoided(ticket, host))
                                        .filter(host -> host.hNominal() >= ticket.submission()
                                                                                 .budget())
                                        .max(Comparator.comparingLong(this::free)));
        }

        Option<Ticket> row(TicketId id) {
            return Option.from(rows.stream().filter(ticket -> ticket.id()
                                                                    .equals(id)).findFirst());
        }

        /// Whether `host` takes one more job beside its bookings and `offeredNow` offers of this poll. Another host's RUNNING rows are not in the queue, so only its open offers count there.
        boolean hasPlace(Host host, int offeredNow) {
            return bookingsOn(host).size() + offeredNow < MAX_JOBS_PER_HOST;
        }

        /// The rows holding `host`'s budget: its `RUNNING` rows and open offers.
        List<Ticket> bookingsOn(Host host) {
            return Stream.concat(rows.stream()
                                     .filter(ticket -> ticket.state() instanceof Running running && running.host()
                                                                                                           .equals(host.name())),
                                 openOffersOn(host))
                         .toList();
        }

        /// When `row` ends on its bound (C-AD4-1 amendment 3): [Admission#endOf] from its accept; none without a run deadline. The accept of a
        /// `RUNNING` row is its `since` (empty is now); of an offer, its `at` plus `OFFER_LIFETIME`; of a candidate, now plus `OFFER_LIFETIME`.
        Option<Instant> end(Ticket row) {
            return row.submission()
                      .spec()
                      .runDeadlineSeconds()
                      .map(seconds -> endOf(accept(row),
                                            seconds));
        }

        private Instant accept(Ticket row) {
            return switch (row.state()) {
                case Running running -> running.since().map(since -> since.value()).or(clock.now().value());
                case Offered offered -> offered.at().value().plus(Ticket.OFFER_LIFETIME);
                default -> clock.now().value().plus(Ticket.OFFER_LIFETIME);
            };
        }

        private Stream<Ticket> openOffersOn(Host host) {
            return openOffers.stream()
                             .filter(ticket -> ticket.state() instanceof Offered offered && offered.host()
                                                                                                   .equals(host.name()));
        }
    }

    /// The walk's accumulator: the polling host's `free` left after this poll's offers, whether this poll made an offer there
    /// (an `--exclusive` ticket needs an empty book), the reservation, and the offered rows.
    record Walk(Field field, long free, boolean offeredHere, Option<Reservation> reservation, List<Ticket> offered) {
        static Walk start(Field field, long withheld) {
            return new Walk(field,
                            field.polling().map(field::free).or(0L) - withheld,
                            withheld > 0,
                            Option.none(),
                            List.of());
        }

        Walk step(Ticket ticket) {
            return reservedHere()
                   ? backfilled(ticket)
                   : placed(ticket);
        }

        List<Offer> offers() {
            return offered.stream()
                          .map(Walk::offer)
                          .toList();
        }

        Ticket offeredRow(Ticket ticket) {
            return Option.from(offered.stream().filter(row -> row.id()
                                                                 .equals(ticket.id())).findFirst()).or(ticket);
        }

        private Walk backfilled(Ticket ticket) {
            return field.polling()
                        .filter(host -> fitsHere(ticket, host))
                        .filter(_ -> backfillSafe(ticket))
                        .flatMap(host -> offeredOn(ticket, host))
                        .or(this);
        }

        private boolean backfillSafe(Ticket ticket) {
            return reservation.map(Reservation::head)
                              .flatMap(field::row)
                              .flatMap(head -> field.polling()
                                                    .map(host -> backfillSafe(ticket, head, host)))
                              .or(false);
        }

        private boolean backfillSafe(Ticket ticket, Ticket head, Host host) {
            var bookings = Stream.concat(field.bookingsOn(host).stream(),
                                         offered.stream()).toList();

            return shadow(head, bookings).flatMap(latest -> finish(ticket).map(end -> endsBefore(end, latest) || leavesRoom(ticket,
                                                                                                                            head,
                                                                                                                            bookings,
                                                                                                                            latest)))
                         .or(false);
        }

        private Option<Instant> finish(Ticket ticket) {
            return field.end(ticket);
        }

        private static boolean endsBefore(Instant finish, Instant shadow) {
            return ! finish.isAfter(shadow);
        }

        /// The shadow: the earliest end of a booking by which the head fits the host (its `free` plus what the bookings ended by then
        /// release; an exclusive head needs every booking ended). None when no known end gets it there.
        private Option<Instant> shadow(Ticket head, List<Ticket> bookings) {
            return Option.from(bookings.stream()
                                       .flatMap(row -> field.end(row)
                                                            .stream())
                                       .filter(end -> headFitsAfter(head, bookings, end))
                                       .min(Comparator.naturalOrder()));
        }

        private boolean headFitsAfter(Ticket head, List<Ticket> bookings, Instant at) {
            return head.submission()
                       .exclusive()
                   ? bookings.stream()
                             .allMatch(row -> field.end(row)
                                                   .filter(end -> !end.isAfter(at))
                                                   .isPresent())
                   : free + releasedBy(bookings, at) >= head.submission()
                                                            .budget();
        }

        private long releasedBy(List<Ticket> bookings, Instant at) {
            return bookings.stream()
                           .filter(row -> field.end(row)
                                               .filter(end -> !end.isAfter(at))
                                               .isPresent())
                           .mapToLong(row -> row.submission()
                                                .budget())
                           .sum();
        }

        /// A `t` that outlives the shadow leaves the head its room: at the shadow the host's `free` less `t` still fits the head.
        private boolean leavesRoom(Ticket ticket, Ticket head, List<Ticket> bookings, Instant shadow) {
            return ! ticket.submission()
                           .exclusive()
                   && !head.submission()
                           .exclusive()
                   && free + releasedBy(bookings, shadow) - ticket.submission()
                                                                  .budget() >= head.submission()
                                                                                   .budget();
        }

        private Walk placed(Ticket ticket) {
            return field.polling()
                        .filter(host -> fitsHere(ticket, host))
                        .flatMap(host -> offeredOn(ticket, host))
                        .or(() -> reservedFor(ticket));
        }

        private boolean reservedHere() {
            return field.polling()
                        .flatMap(host -> reservation.filter(held -> held.host()
                                                                        .equals(host.name())))
                        .isPresent();
        }

        private boolean fitsHere(Ticket ticket, Host host) {
            return ! ticket.submission()
                           .pinnedElsewhere(host.name()) && !field.softAvoided(ticket, host) && ticket.runnableOn(host) && field.hasPlace(host,
                                                                                                                                          offered.size()) && (ticket.submission()
                                                                                                                                                                    .exclusive()
                                                                                                                                                              ? !offeredHere && field.bookEmpty(host)
                                                                                                                                                              : ticket.submission()
                                                                                                                                                                      .budget() <= free);
        }

        private Option<Walk> offeredOn(Ticket ticket, Host host) {
            return host.liveEpoch()
                       .map(epoch -> withOffer(ticket.offeredTo(host.name(),
                                                                epoch,
                                                                field.clock().now())));
        }

        private Walk withOffer(Ticket row) {
            return new Walk(field,
                            row.submission().exclusive()
                            ? 0
                            : free - row.submission().budget(),
                            true,
                            reservation,
                            Stream.concat(offered.stream(), Stream.of(row)).toList());
        }

        private Walk reservedFor(Ticket ticket) {
            return reservation.isEmpty() && fitsNoOtherHost(ticket)
                   ? new Walk(field,
                              free,
                              offeredHere,
                              field.reservable(ticket).map(host -> Reservation.reservation(ticket.id(), host.name())),
                              offered)
                   : this;
        }

        private boolean fitsNoOtherHost(Ticket ticket) {
            return field.offerable()
                        .stream()
                        .filter(host -> field.polling()
                                             .filter(polling -> polling.name()
                                                                       .equals(host.name()))
                                             .isEmpty())
                        .noneMatch(host -> field.fitsOther(ticket, host));
        }

        private static Offer offer(Ticket row) {
            return Offer.offer(row.id(),
                               row.lastSeq(),
                               row.submission().spec(),
                               row.submission().budget(),
                               row.submission().deadline(),
                               row.submission().source());
        }
    }
}
