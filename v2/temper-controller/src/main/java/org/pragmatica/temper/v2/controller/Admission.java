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
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// AD3-AD4 and AD8: `offers(queue, hosts, poll) -> offers`, called by the Agents slice in the poll's transaction, and the
/// submit's guard (F14). Pure: the caller reads the rows and writes `changed`.
///
/// The order (AD4) is [WalkOrder]'s: priority descending, then submit time, where a quick job below priority 5 counts as submitted an hour earlier. Each poll first applies the lazy rows to the whole queue (an offer
/// older than `K` returns to `WAITING`, a `WAITING` ticket past its deadline seals `EXPIRED`; IB3, AD8), then walks the
/// `WAITING` tickets in order:
/// - a ticket that fits the polling host's `free` (less what this poll and the host's open offers already hold) is offered
///   there; `--exclusive` fits only a host whose job book is empty and that holds no open offer;
/// - a ticket that fits no offerable host's `free` can reserve one whose `H_nominal >= b`: the host held for it already, else the one with the most `free`. On a reserved host the
///   walk then offers only a backfill (C-AD4-1, EASY backfill with a shadow bound), below. At most one reservation is on a host, and there are three kinds:
///   the ordinary one, of the first such ticket that more than one host could take; one for each ticket that a single host can take, on that host (temper#570); and the aged one;
/// - the aged one (temper#598) goes, before the walk and whatever its priority, to one ticket that has waited longer than `AGED`: the oldest that a host is held for, else the oldest that
///   fits no host now. At most one over all hosts, so at most one host at a time leaves the order of priority;
/// - the host keeps its reservation in its report (`Report.hold`) from poll to poll. It ends when the ticket is no longer `WAITING` (it started anywhere, was cancelled, lapsed), when the host
///   cannot be offered work or could no longer take the ticket, and when a ticket before it in the order takes the ordinary reservation;
/// - a ticket with no such host reserves nothing (F14): it waits, raises `budget-exceeds-fleet` when no ACTIVE host has
///   `H_nominal >= b` (`Alarms`), and expires at its deadline.
///
/// Backfill (C-AD4-1, amendment 2): a ticket `t` behind the head, on the polling host the head reserves, is offered when `t` fits (the exclusive
/// rule as for any offer) and the head still does not fit the host (true by construction: the head reserved it because it did not),
/// and either `t`'s end <= shadow, or `t` may outlive the shadow because
/// `free + (bookings ended by shadow) - t.b >= head.b` (not for an exclusive `t` or head: that needs an empty book).
/// A `t` that takes the head's fixed ports (temper#604) is never a backfill, also when it ends by the shadow: while it runs the head is passed over without a
/// reservation, others take the memory the head waits for, and a stream of such jobs would hold the head back without bound.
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
/// head with no reservable host passes the ordinary reservation on to the next one; the polling host is "the first host where it fits"
/// for the tickets it fits (offers are made only to the caller of a poll); `free` and `b` are one unit (the agent's); a row with no
/// run deadline (the agent refuses such a spec, so only a candidate or a stale row) has no known end: it never releases its budget,
/// and a candidate without one is never backfilled; no known end that fits the head leaves the shadow unknown and nothing is backfilled.
/// Why the no-run-deadline guess is safe (CTO): the shadow is computed assuming that row never releases its budget. Its real release can only
/// add free memory, so at the computed shadow the real free memory is at least what was assumed and the head still fits; the guarantee (the head
/// starts no later than the shadow from the bounds) holds. Such a row can widen backfill (a later shadow admits more); it cannot break the bound.
/// The bookings include this poll's own earlier offers, which leaves the shadow where it was. Corrects the C-AD4-1 text (lead accepted): the shadow is
/// the earliest end by which the head fits, not the latest end of all rows (with a long-running small job the latest end is after the head
/// could start), and the room check uses the reported `free` instead of `H_nominal` less the bookings (the same when the agent's book is
/// the host's only use, stricter when it is not). On an overbooked host the shadow and the room check count from the smaller of the two (`Walk.room`, O-1224).
public record Admission(List<Ticket> changed, List<Offer> offers, List<Reservation> reservations) {
    /// C-AD4-1: clock skew between controller and agent.
    static final Duration MARGIN = Duration.ofSeconds(60);
    /// At most this many jobs on a host (temper#576): RUNNING rows, open offers and this poll's offers together. A host at the cap is offered nothing.
    /// A host with more memory for jobs than five times [#MEMORY_PER_JOB] takes one job for each full share: 8 on a 64 GB server. GUESS: 7 GiB a job;
    /// what settles it is a run of 8 small jobs on such a server (8 if its 12 threads carry them, else 6).
    /// An overbooked host takes the number its operator set (O-1224).
    static final int JOBS_PER_HOST = 5;
    static final long MEMORY_PER_JOB = 7L<< 30;
    /// How long a ticket waits before its reservation also holds against tickets of a higher priority (temper#598). GUESS: 60 minutes; what settles it is the wait of the
    /// large tickets (more than half of a host) in the week after it is live: shorten it while their longest waits stay above two hours, lengthen it when raised tickets wait for them.
    /// `PollTransaction`'s third candidate read uses it too.
    public static final Duration AGED = Duration.ofMinutes(60);

    static long maxJobs(Host host) {
        return host.overbook()
                   .map(Overbook::jobs)
                   .map(Integer::longValue)
                   .or(Math.max(JOBS_PER_HOST,
                                host.hNominal() / MEMORY_PER_JOB));
    }

    /// The one end-time function (C-AD4-1 amendment 3), for running rows and candidates alike: the controller's backstop bound from the accept
    /// (`Ticket#runBound`: `SealBound.PREPARE` + run deadline) plus the skew `MARGIN`. Every bound it gives is an overestimate (the unit starts at most
    /// `PREPARE` after the accept and an early finish ends sooner), which only moves the shadow later and is sound under the EASY guarantee.
    static Instant endOf(Instant accept, long runDeadlineSeconds) {
        return accept.plus(Ticket.runBound(runDeadlineSeconds))
                     .plus(MARGIN);
    }

    public static Admission admission(List<Ticket> changed, List<Offer> offers, List<Reservation> reservations) {
        return new Admission(List.copyOf(changed), List.copyOf(offers), List.copyOf(reservations));
    }

    /// The reservation that holds `host`: at most one does.
    public Option<Reservation> reservationOn(HostName host) {
        return Reservation.on(reservations, host);
    }

    /// AD4's reservation: `head` holds `host` until it runs.
    public record Reservation(TicketId head, HostName host) {
        public static Reservation reservation(TicketId head, HostName host) {
            return new Reservation(head, host);
        }

        private static Option<Reservation> on(List<Reservation> reservations, HostName host) {
            return Option.from(reservations.stream().filter(held -> held.host()
                                                                        .equals(host)).findFirst());
        }
    }

    /// `queue` is every `WAITING` and `OFFERED` row and every `RUNNING` row (those of `polling` are the backfill's shadow, the others hold fixed ports);
    /// `polling` the host whose poll this is, already `reported` in `fleet`.
    /// `changed` are the rows this poll writes: the lapsed ones and the new offers. A job of another host is never one: this poll holds no lock on its row.
    public static Admission offers(List<Ticket> queue, Fleet fleet, HostName polling, ReadClock clock) {
        return offers(queue, fleet, polling, clock, 0);
    }

    /// [#offers] with `withheld` memory of `polling` that no row of `queue` shows (#556): the walk starts from that much less and, when it is
    /// above 0, offers no `--exclusive` ticket there.
    static Admission offers(List<Ticket> queue, Fleet fleet, HostName polling, ReadClock clock, long withheld) {
        var lapsed = queue.stream()
                          .map(ticket -> Field.runsElsewhere(ticket, polling)
                                         ? ticket
                                         : ticket.lapsed(clock))
                          .toList();
        var walk = walked(lapsed, Field.field(fleet, polling, lapsed, clock), withheld);
        var after = lapsed.stream().map(ticket -> walk.offeredRow(ticket)).toList();

        return admission(changedRows(queue, after), walk.offers(), walk.reservations());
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
        return judged(ticket, fleet).stream()
                     .noneMatch(host -> host.hNominal() >= ticket.submission()
                                                                 .budget());
    }

    /// The hosts [#exceedsFleet] judges the ticket's memory by.
    private static List<Host> judged(Ticket ticket, Fleet fleet) {
        var asked = asked(ticket, fleet);
        var fitting = asked.stream().filter(host -> host.builds(ticket.submission().spec())).toList();

        return fitting.isEmpty()
               ? asked
               : fitting;
    }

    /// The largest `--mem` (whole GiB) that one of `hosts` takes; 0 without a host.
    private static long largestMem(List<Host> hosts) {
        return hosts.stream()
                    .mapToLong(Host::hNominal)
                    .max()
                    .orElse(0L) >> 30;
    }

    /// `no-host-runs-kind` (#550): a kind that is announced and that no ACTIVE host (the pinned one, when pinned) has reported. More memory anywhere would not start the ticket.
    public static boolean noHostRunsKind(Ticket ticket, Fleet fleet) {
        var kind = ticket.submission().spec().kind();

        return kind.announced() && fleet.hosts()
                                        .stream()
                                        .filter(host -> waitsFor(ticket, host))
                                        .noneMatch(host -> host.runs(kind));
    }

    /// `no-host-holds-repository` (#565): ACTIVE hosts (the pinned one, when pinned) run the ticket's kind and none of them has a mirror of its repository. A host that
    /// names no mirrors counts as having it, and with no such host at all the repository is not what the ticket waits for.
    public static boolean noHostHoldsRepository(Ticket ticket, Fleet fleet) {
        var asked = asked(ticket, fleet);

        return ! asked.isEmpty() && asked.stream()
                                         .noneMatch(host -> host.holds(ticket.submission().spec().repo()));
    }

    /// A host the ticket waits for: every ACTIVE one, or the pinned one alone, also while it is `DRAINING`. Whoever drained that host knows it, and the ticket starts when it opens again;
    /// what the host could not do once open (its kinds, its mirrors, its `H_nominal`) is still an alarm.
    private static boolean waitsFor(Ticket ticket, Host host) {
        return host.state() == HostState.ACTIVE && !ticket.submission()
                                                          .pinnedElsewhere(host.name()) || host.state() == HostState.DRAINING && ticket.submission()
                                                                                                                                       .pin()
                                                                                                                                       .filter(host.name()::equals)
                                                                                                                                       .isPresent();
    }

    /// The hosts the ticket waits for that run its kind.
    private static List<Host> asked(Ticket ticket, Fleet fleet) {
        return fleet.hosts()
                    .stream()
                    .filter(host -> waitsFor(ticket, host))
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
                                                                submission.budget(),
                                                                largestMem(pinned(pin, fleet).hosts())),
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
                     .filter(BudgetExceedsFleet.budgetExceedsFleet(submission.budget(),
                                                                   largestMem(judged(Ticket.waiting(submission),
                                                                                     fleet))),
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
        var waiting = lapsed.stream().filter(Ticket::isWaiting).toList();

        return waiting.stream()
                      .sorted(WalkOrder.ORDER)
                      .reduce(Walk.start(field, withheld).aged(waiting),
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
    /// open offers (the agent's `free` does not count an offer until it is accepted). `elsewhere` are the `RUNNING` rows of the other hosts: they count for their fixed ports only.
    record Field(Option<Host> polling,
                 List<Host> offerable,
                 List<Ticket> openOffers,
                 List<Ticket> rows,
                 List<Ticket> elsewhere,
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
                             lapsed.stream().filter(ticket -> !runsElsewhere(ticket, polling)).toList(),
                             lapsed.stream().filter(ticket -> runsElsewhere(ticket, polling)).toList(),
                             clock);
        }

        private static boolean runsElsewhere(Ticket ticket, HostName polling) {
            return ticket.state() instanceof Running running && !running.host()
                                                                        .equals(polling);
        }

        long free(Host host) {
            return host.report()
                       .map(Report::free)
                       .or(0L) - openOffersOn(host).mapToLong(ticket -> ticket.submission()
                                                                              .budget())
                                             .sum();
        }

        boolean bookEmpty(Host host) {
            return host.bookEmpty() && openOffersOn(host).findAny()
                                                   .isEmpty();
        }

        /// #538: a re-book prefers any host but the one it ran on: that host is skipped while another offerable host could take the ticket, never when it is the only one.
        private boolean softAvoided(Ticket ticket, Host host, List<Ticket> offered) {
            return ticket.submission()
                         .avoids(host.name())
                   && offerable.stream()
                               .anyMatch(other -> !other.name()
                                                        .equals(host.name())
                                                  && open(ticket, other, offered)
                                                  && hasPlace(other, 0)
                                                  && holds(other, ticket));
        }

        /// What bars `host` from the ticket however much memory it has: a pin elsewhere, a kind, a mirror or a refusal, and a job there with the ticket's fixed ports (temper#604).
        /// Every rule that asks about a host asks here, through [#takesNow] or [#takesOnceEmpty]: a host with the ports taken neither takes the ticket, nor counts as the other host
        /// that will, nor holds a reservation for it. `offered` are the offers of this poll.
        private boolean open(Ticket ticket, Host host, List<Ticket> offered) {
            return ! ticket.submission()
                           .pinnedElsewhere(host.name())
                   && ticket.runnableOn(host)
                   && portsFree(ticket, host, offered);
        }

        private boolean portsFree(Ticket ticket, Host host, List<Ticket> offered) {
            return portsFree(ticket,
                             host,
                             Stream.of(rows, elsewhere, offered).flatMap(List::stream));
        }

        /// Whether none of `jobs` that is on `host` has the ticket's fixed ports (temper#604); `Alarms` asks it too.
        static boolean portsFree(Ticket ticket, Host host, Stream<Ticket> jobs) {
            return jobs.filter(row -> isOn(row, host))
                       .noneMatch(row -> FixedPorts.clash(ticket.submission().spec(),
                                                          row.submission().spec()));
        }

        private static boolean isOn(Ticket row, Host host) {
            return switch (row.state()) {
                case Running running -> running.host().equals(host.name());
                case Offered offer -> offer.host().equals(host.name());
                default -> false;
            };
        }

        /// Whether `host` takes the ticket now, with `left` of its memory.
        boolean takesNow(Ticket ticket, Host host, long left, List<Ticket> offered) {
            return open(ticket, host, offered) && !softAvoided(ticket, host, offered) && hasPlace(host,
                                                                                                  offered.stream()
                                                                                                         .filter(row -> isOn(row,
                                                                                                                             host))
                                                                                                         .count()) && (ticket.submission()
                                                                                                                             .exclusive()
                                                                                                                       ? bookEmpty(host)
                                                                                                                       : fitsMemory(ticket,
                                                                                                                                    host,
                                                                                                                                    left));
        }

        /// Whether `host` takes the ticket once its jobs are gone. Ports that are taken bar it here too: its own poll passes the ticket over and drains nothing for it.
        private boolean takesOnceEmpty(Ticket ticket, Host host, List<Ticket> offered) {
            return open(ticket, host, offered)
                   && !softAvoided(ticket, host, offered)
                   && holds(host, ticket);
        }

        /// Whether a job that is not exclusive fits `left` of the host's memory. The agent of an overbooked host reports free above `H`, and one job never gets more than `H` (O-1224).
        boolean fitsMemory(Ticket ticket, Host host, long left) {
            return ticket.submission()
                         .budget() <= Math.min(left, reportedH(host));
        }

        /// Whether `host`, once empty, holds the ticket. On an overbooked host the `H` of its latest poll counts too: free above it would else keep a head waiting there for ever.
        private static boolean holds(Host host, Ticket ticket) {
            var budget = ticket.submission().budget();

            return host.hNominal() >= budget && (host.overbook()
                                                     .isEmpty() || reportedH(host) >= budget);
        }

        static long reportedH(Host host) {
            return host.report()
                       .map(Report::h)
                       .or(0L);
        }

        /// The offerable hosts that take the ticket once their jobs are gone.
        List<Host> ableOnceEmpty(Ticket ticket, List<Ticket> offered) {
            return offerable.stream()
                            .filter(host -> takesOnceEmpty(ticket, host, offered))
                            .toList();
        }

        /// The one of `able` that is held for the ticket already (temper#598). Two hosts' polls can each have taken it in the same moment: the later hold stays (of two of one time
        /// the first by name), and the other host drops its own at its next poll.
        static Option<Host> holder(Ticket ticket, List<Host> able) {
            return Option.from(able.stream()
                                   .filter(host -> host.heldSince(ticket.id())
                                                       .isPresent())
                                   .min(Comparator.<Host, Instant> comparing(host -> heldSince(ticket, host),
                                                                             Comparator.reverseOrder())
                                                  .thenComparing(host -> host.name()
                                                                             .text())));
        }

        private static Instant heldSince(Ticket ticket, Host host) {
            return host.heldSince(ticket.id())
                       .map(UtcInstant::value)
                       .or(Instant.MIN);
        }

        /// The host that takes the reservation: the one that is held for the ticket already, else the one with the most free. Were the free to decide at each poll, the reservation would
        /// change hosts, and the host it left would be filled again (temper#598; first seen on overbooked hosts, O-1224). An earlier start on another host is still taken, by the offer.
        Option<Host> reservable(Ticket ticket, List<Host> able) {
            return holder(ticket, able).orElse(() -> Option.from(able.stream().max(Comparator.comparingLong(this::free))));
        }

        Option<Ticket> row(TicketId id) {
            return Option.from(rows.stream().filter(ticket -> ticket.id()
                                                                    .equals(id)).findFirst());
        }

        /// Whether `host` takes one more job beside its bookings and `offeredNow` offers of this poll. Of another host only the open offers count, not its RUNNING rows (`elsewhere`).
        boolean hasPlace(Host host, long offeredNow) {
            return bookingsOn(host).size() + offeredNow < maxJobs(host) && !heldAlone(host);
        }

        /// An exclusive job is alone on its host, also where the agent still reports free beside it: its budget is at most three quarters of the machine's memory, which on a large host is less than `H`.
        private boolean heldAlone(Host host) {
            return bookingsOn(host).stream()
                             .anyMatch(row -> row.submission()
                                                 .exclusive());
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
    /// (an `--exclusive` ticket needs an empty book), the reservations (at most one on a host), whether the ordinary one is taken, and the offered rows.
    record Walk(Field field,
                long free,
                long withheld,
                boolean offeredHere,
                List<Reservation> reservations,
                boolean ordinaryTaken,
                List<Ticket> offered) {
        static Walk start(Field field, long withheld) {
            return new Walk(field,
                            field.polling().map(field::free).or(0L) - withheld,
                            withheld,
                            withheld > 0,
                            List.of(),
                            false,
                            List.of());
        }

        /// The one reservation that holds against a higher priority, taken before the walk: of the tickets that have waited longer than [Admission#AGED], oldest first, the first that a host is
        /// held for already, else the first that no host takes now. On the polling host it is offered first or everything else is a backfill; elsewhere it is noted and the ticket is walked at its place.
        Walk aged(List<Ticket> waiting) {
            var old = waiting.stream()
                             .filter(ticket -> field.clock()
                                                    .pastBy(ticket.submission().submittedAt(),
                                                            AGED))
                             .sorted(Comparator.<Ticket, Instant> comparing(ticket -> ticket.submission()
                                                                                            .submittedAt()
                                                                                            .value()).thenComparing(ticket -> ticket.id()
                                                                                                                                    .value()))
                             .toList();

            return Option.from(old.stream().filter(this::isHeld).findFirst())
                         .orElse(() -> Option.from(old.stream().filter(this::waitsForRoom).findFirst()))
                         .map(this::agedFirst)
                         .or(this);
        }

        private boolean isHeld(Ticket ticket) {
            return Field.holder(ticket, able(ticket)).isPresent();
        }

        private boolean waitsForRoom(Ticket ticket) {
            return ! able(ticket).isEmpty() && field.offerable()
                                                    .stream()
                                                    .noneMatch(host -> takesNow(ticket, host));
        }

        private Walk agedFirst(Ticket ticket) {
            return field.reservable(ticket,
                                    able(ticket))
                        .map(host -> isPolling(host)
                                     ? offeredHere(ticket).or(() -> reserved(ticket, host, false))
                                     : reserved(ticket, host, false))
                        .or(this);
        }

        private List<Host> able(Ticket ticket) {
            return field.ableOnceEmpty(ticket, offered);
        }

        Walk step(Ticket ticket) {
            return isOffered(ticket) || isHeadHere(ticket)
                   ? this
                   : reservedHere()
                     ? backfilled(ticket)
                     : placed(ticket);
        }

        private boolean isOffered(Ticket ticket) {
            return offered.stream()
                          .anyMatch(row -> row.id()
                                              .equals(ticket.id()));
        }

        private boolean isHead(Ticket ticket) {
            return reservations.stream()
                               .anyMatch(held -> held.head()
                                                     .equals(ticket.id()));
        }

        private boolean isHeadHere(Ticket ticket) {
            return here().filter(held -> held.head()
                                             .equals(ticket.id()))
                       .isPresent();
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
            return here().map(Reservation::head)
                       .flatMap(field::row)
                       .filter(head -> !FixedPorts.clash(ticket.submission().spec(),
                                                         head.submission().spec()))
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
                   : roomAt(bookings, at) >= head.submission()
                                                 .budget();
        }

        /// What the host surely has at `at` for a job that starts then.
        private long roomAt(List<Ticket> bookings, Instant at) {
            return field.polling()
                        .map(host -> room(host, bookings))
                        .or(free) + releasedBy(bookings, at);
        }

        /// The free the shadow counts from: the reported one, and with bookings that may pass `H` at most `H` less those bookings (below 0 too). The agent never reports less
        /// than that; what it reports above it is memory that is free now and need not be when the head starts (O-1224). `withheld` is in no booking, so it is taken off here.
        /// KNOWN LIMIT: a job in the agent's book that no row shows (a held id this controller revoked, an unreadable RUNNING row, #556) is not counted, so the shadow can be too early.
        private long room(Host host, List<Ticket> bookings) {
            var h = Field.reportedH(host);
            var booked = bookings.stream().mapToLong(row -> row.submission()
                                                               .budget()).sum();

            return host.overbook()
                       .isPresent() || booked > h
                   ? Math.min(free, h - booked - withheld)
                   : free;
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
                   && roomAt(bookings, shadow) - ticket.submission()
                                                       .budget() >= head.submission()
                                                                        .budget();
        }

        private Walk placed(Ticket ticket) {
            return offeredHere(ticket).or(() -> reservedFor(ticket));
        }

        private Option<Walk> offeredHere(Ticket ticket) {
            return field.polling()
                        .filter(host -> fitsHere(ticket, host))
                        .flatMap(host -> offeredOn(ticket, host));
        }

        /// The reservation that holds the polling host.
        private Option<Reservation> here() {
            return field.polling()
                        .flatMap(host -> Reservation.on(reservations,
                                                        host.name()));
        }

        private boolean reservedHere() {
            return here().isPresent();
        }

        private boolean isPolling(Host host) {
            return field.polling()
                        .filter(polling -> polling.name()
                                                  .equals(host.name()))
                        .isPresent();
        }

        private boolean isTaken(Host host) {
            return Reservation.on(reservations,
                                  host.name())
                              .isPresent();
        }

        private boolean fitsHere(Ticket ticket, Host host) {
            return ! (ticket.submission()
                            .exclusive() && offeredHere)
                   && field.takesNow(ticket, host, free, offered);
        }

        /// Whether `host` takes the ticket at its next poll, the polling host now.
        private boolean takesNow(Ticket ticket, Host host) {
            return isPolling(host)
                   ? fitsHere(ticket, host)
                   : field.takesNow(ticket, host, field.free(host), offered);
        }

        private Option<Walk> offeredOn(Ticket ticket, Host host) {
            return host.liveEpoch()
                       .map(epoch -> withOffer(ticket.offeredTo(host.name(),
                                                                epoch,
                                                                field.clock().now())));
        }

        /// The offer ends a reservation the ticket has on another host.
        private Walk withOffer(Ticket row) {
            return new Walk(field,
                            row.submission().exclusive()
                            ? 0
                            : free - row.submission().budget(),
                            withheld,
                            true,
                            reservations.stream().filter(held -> !held.head()
                                                                      .equals(row.id())).toList(),
                            ordinaryTaken,
                            Stream.concat(offered.stream(), Stream.of(row)).toList());
        }

        private Walk reserved(Ticket ticket, Host host, boolean ordinary) {
            return new Walk(field,
                            free,
                            withheld,
                            offeredHere,
                            Stream.concat(reservations.stream(),
                                          Stream.of(Reservation.reservation(ticket.id(),
                                                                            host.name())))
                                  .toList(),
                            ordinaryTaken || ordinary,
                            offered);
        }

        /// The reservation of a ticket that the polling host does not take. A ticket that one host alone can take reserves that host and leaves the ordinary reservation to the next one,
        /// so it holds back no ticket that another host can take (temper#570); the ordinary one is the first other ticket's that no host takes now, or that a host is held for already.
        private Walk reservedFor(Ticket ticket) {
            var able = able(ticket);

            return isHead(ticket)
                   ? this
                   : able.size() == 1
                     ? reservedForOne(ticket, able.getFirst())
                     : reservedForAny(ticket,
                                      able.stream().filter(host -> !isTaken(host)).toList());
        }

        private Walk reservedForOne(Ticket ticket, Host host) {
            return ! isTaken(host) && (host.heldSince(ticket.id())
                                           .isPresent() || !takesNow(ticket, host))
                   ? reserved(ticket, host, false)
                   : this;
        }

        private Walk reservedForAny(Ticket ticket, List<Host> open) {
            return ! ordinaryTaken && (Field.holder(ticket, open).isPresent() || fitsNoFreeHost(ticket))
                   ? field.reservable(ticket, open)
                          .map(host -> reserved(ticket, host, true))
                          .or(this)
                   : this;
        }

        /// Whether no host takes the ticket now. A host that is reserved in this walk does not count: it takes only what its head allows.
        private boolean fitsNoFreeHost(Ticket ticket) {
            return field.offerable()
                        .stream()
                        .filter(host -> !isTaken(host))
                        .noneMatch(host -> takesNow(ticket, host));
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
