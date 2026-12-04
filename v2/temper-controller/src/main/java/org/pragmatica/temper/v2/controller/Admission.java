package org.pragmatica.temper.v2.controller;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.ControllerError.BudgetExceedsFleet;
import org.pragmatica.temper.v2.controller.ControllerError.BudgetExceedsHost;
import org.pragmatica.temper.v2.controller.ControllerError.PinnedHostUnknown;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.record.TicketId;

/// AD3-AD4 and AD8: `offers(queue, hosts, poll) -> offers`, called by the Agents slice in the poll's transaction, and the
/// submit's guard (F14). Pure: the caller reads the rows and writes `changed`.
///
/// The order (AD4): priority descending, then submit time. Each poll first applies the lazy rows to the whole queue (an offer
/// older than `K` returns to `WAITING`, a `WAITING` ticket past its deadline seals `EXPIRED`; IB3, AD8), then walks the
/// `WAITING` tickets in order:
/// - a ticket that fits the polling host's `free` (less what this poll and the host's open offers already hold) is offered
///   there; `--exclusive` fits only a host whose job book is empty and that holds no open offer;
/// - the first ticket that fits no offerable host's `free` reserves the offerable host with the most `free` among those whose
///   `H_nominal >= b`; no other ticket is offered on the reserved host until the reservation is gone;
/// - a ticket with no such host reserves nothing (F14): it waits, raises `budget-exceeds-fleet` when no ACTIVE host has
///   `H_nominal >= b` (`Alarms`), and expires at its deadline.
///
/// Offerable hosts are ACTIVE, with a live epoch, not `STALE` (IB5's reservation row, `HostSilence.offerable`).
/// MARKED GUESSES: "the head of the highest class that fits no host" is read as the first such ticket in the order, and a
/// head with no reservable host passes the reservation on to the next one; the polling host is "the first host where it fits"
/// for the tickets it fits (offers are made only to the caller of a poll); `free` and `b` are one unit (the agent's).
public record Admission(List<Ticket> changed, List<Offer> offers, Option<Reservation> reservation) {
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

    /// `queue` is every `WAITING` and `OFFERED` row; `polling` the host whose poll this is, already `reported` in `fleet`.
    /// `changed` are the rows this poll writes: the lapsed ones and the new offers.
    public static Admission offers(List<Ticket> queue, Fleet fleet, HostName polling, ReadClock clock) {
        var lapsed = queue.stream()
                          .map(ticket -> ticket.lapsed(clock))
                          .toList();
        var walk = walked(lapsed, Field.field(fleet, polling, lapsed, clock));
        var after = lapsed.stream()
                          .map(ticket -> walk.offeredRow(ticket))
                          .toList();
        return admission(changedRows(queue, after), walk.offers(), walk.reservation());
    }

    /// F14, the submit's guard: `b <= H_nominal(h)` when pinned, else `b <= max H_nominal` over the ACTIVE hosts (`ACTIVE`
    /// excludes `DRAINING`). The spec's own `b <= 0.75 MemTotal` is `Spec.parse`'s (VR4).
    public static Result<Submission> admissible(Submission submission, Fleet fleet) {
        return submission.pin()
                         .map(pin -> pinnedAdmissible(submission, pin, fleet))
                         .or(() -> fleetAdmissible(submission, fleet));
    }

    /// `budget-exceeds-fleet` (AD4, §9): no ACTIVE host (the pinned one, when pinned) has `H_nominal >= b`.
    public static boolean exceedsFleet(Ticket ticket, Fleet fleet) {
        return fleet.hosts()
                    .stream()
                    .filter(host -> host.state() == HostState.ACTIVE)
                    .filter(host -> !ticket.submission()
                                           .pinnedElsewhere(host.name()))
                    .noneMatch(host -> host.hNominal() >= ticket.submission()
                                                                .budget());
    }

    private static Result<Submission> pinnedAdmissible(Submission submission, HostName pin, Fleet fleet) {
        return fleet.host(pin)
                    .toResult(PinnedHostUnknown.pinnedHostUnknown(pin))
                    .filter(BudgetExceedsHost.budgetExceedsHost(pin, submission.budget()),
                            host -> host.hNominal() >= submission.budget())
                    .map(_ -> submission);
    }

    private static Result<Submission> fleetAdmissible(Submission submission, Fleet fleet) {
        return Result.success(submission)
                     .filter(BudgetExceedsFleet.budgetExceedsFleet(submission.budget()),
                             _ -> !exceedsFleet(Ticket.waiting(submission), fleet));
    }

    private static Walk walked(List<Ticket> lapsed, Field field) {
        return lapsed.stream()
                     .filter(Ticket::isWaiting)
                     .sorted(ORDER)
                     .reduce(Walk.start(field), Walk::step, (left, right) -> right);
    }

    private static List<Ticket> changedRows(List<Ticket> before, List<Ticket> after) {
        return after.stream()
                    .filter(row -> !before.contains(row))
                    .toList();
    }

    /// What one poll's walk reads and does not change: the polling host when it is offerable, the offerable hosts, and the
    /// open offers (the agent's `free` does not count an offer until it is accepted).
    record Field(Option<Host> polling, List<Host> offerable, List<Ticket> openOffers, ReadClock clock) {
        static Field field(Fleet fleet, HostName polling, List<Ticket> lapsed, ReadClock clock) {
            var offerable = fleet.hosts()
                                 .stream()
                                 .filter(host -> HostSilence.offerable(host, clock))
                                 .filter(host -> host.report()
                                                     .isPresent())
                                 .toList();
            return new Field(Option.from(offerable.stream()
                                                  .filter(host -> host.name()
                                                                      .equals(polling))
                                                  .findFirst()),
                             offerable,
                             lapsed.stream()
                                   .filter(ticket -> ticket.state() instanceof Offered)
                                   .toList(),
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

        boolean fitsOther(Ticket ticket, Host host) {
            return !ticket.submission()
                          .pinnedElsewhere(host.name()) && (ticket.submission()
                                                                  .exclusive()
                                                            ? bookEmpty(host)
                                                            : ticket.submission()
                                                                    .budget() <= free(host));
        }

        Option<Host> reservable(Ticket ticket) {
            return Option.from(offerable.stream()
                                        .filter(host -> !ticket.submission()
                                                               .pinnedElsewhere(host.name()))
                                        .filter(host -> host.hNominal() >= ticket.submission()
                                                                                 .budget())
                                        .max(Comparator.comparingLong(this::free)));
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
        static Walk start(Field field) {
            return new Walk(field, field.polling()
                                        .map(field::free)
                                        .or(0L), false, Option.none(), List.of());
        }

        Walk step(Ticket ticket) {
            return reservedHere()
                   ? this
                   : placed(ticket);
        }

        List<Offer> offers() {
            return offered.stream()
                          .map(Walk::offer)
                          .toList();
        }

        Ticket offeredRow(Ticket ticket) {
            return Option.from(offered.stream()
                                      .filter(row -> row.id()
                                                        .equals(ticket.id()))
                                      .findFirst())
                         .or(ticket);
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
            return !ticket.submission()
                          .pinnedElsewhere(host.name()) && (ticket.submission()
                                                                  .exclusive()
                                                            ? !offeredHere && field.bookEmpty(host)
                                                            : ticket.submission()
                                                                    .budget() <= free);
        }

        private Option<Walk> offeredOn(Ticket ticket, Host host) {
            return host.liveEpoch()
                       .map(epoch -> withOffer(ticket.offeredTo(host.name(),
                                                                epoch,
                                                                field.clock()
                                                                     .now())));
        }

        private Walk withOffer(Ticket row) {
            return new Walk(field,
                            row.submission()
                               .exclusive()
                            ? 0
                            : free - row.submission()
                                        .budget(),
                            true,
                            reservation,
                            Stream.concat(offered.stream(), Stream.of(row))
                                  .toList());
        }

        private Walk reservedFor(Ticket ticket) {
            return reservation.isEmpty() && fitsNoOtherHost(ticket)
                   ? new Walk(field, free, offeredHere, field.reservable(ticket)
                                                              .map(host -> Reservation.reservation(ticket.id(),
                                                                                                    host.name())),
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
                               row.submission()
                                  .spec(),
                               row.submission()
                                  .budget(),
                               row.submission()
                                  .deadline(),
                               row.submission()
                                  .source());
        }
    }
}
