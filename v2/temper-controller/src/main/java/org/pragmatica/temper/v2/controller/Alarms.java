package org.pragmatica.temper.v2.controller;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// §9, the alarm list as a pure function of state: each alarm is computed on read and open while its condition holds.
///
/// | Alarm | Open while |
/// |---|---|
/// | `offer-refused(<id>)` | the ticket is `WAITING` after a `refused[]` (AD10), until its next offer; an `agent-failed` refusal carries that reason |
/// | `budget-exceeds-fleet(<id>)` | a `WAITING` ticket has `b` above every ACTIVE host's `H_nominal` (AD4) |
/// | `no-host-runs-kind(<id>: <kind>)` | a `WAITING` ticket's kind is one no ACTIVE host (the pinned one, when pinned, also `DRAINING`) has reported (#550); its budget is then not asked about |
/// | `no-host-holds-repository(<id>: <repo>)` | a `WAITING` ticket's repository is one no ACTIVE host that runs its kind (the pinned one, when pinned) has a mirror of (#565): its mirror left after the submit |
/// | `host-stale(<h>)` | h is `STALE` (IB5) |
/// | the agent's local alarms (`foreign-unit`, `container-leaked`, `partition-drift`, `arc-uncapped`, `reserve-low`, `upload-refused`, `v1-present`, and any other it reports), `<name>(<h>)` | h's latest poll lists it, h live |
/// | `window-unreadable(<h>)` | the agent's latest poll lists it (an unreadable kill window); the host is also refused offers, see `HostSilence.offerable` |
/// | `headroom-unknown(<h>)` | the agent's latest poll lists it (a headroom read failed); the host is listed with no capacity and refused offers, see `HostSilence.offerable` |
/// | `revoked-held(<id>)` | the answer to h's latest poll revoked an id that poll held (§5.1), h live |
/// | `upload-refused(<id>)` | a `PUT records` of the ticket was refused (IB4: not the sealed hash, or no statement of it) and the ticket is not `INGESTED` |
/// | `slot-unfilled(<h>)` | h is ACTIVE with a free slot, the rule that grants (`Admission.offers`, run now for h over its last report) would offer it a ticket, and more than 30 s have passed since `max(the host's latest slot release (`Report.releasedAt`), its latest poll held by a reservation (`Report.reservedAt`), the earliest `eligible_since` of the tickets it would offer)`: a free slot and an eligible waiter the polls did not join, however often h polls (C-QUEUE-CONVOY, G-S4) |
/// | `host-idle(<h>)` | h is ACTIVE and not `STALE`, its polls have held no job for more than 10 minutes (`Report.idleSince`), and a `WAITING` ticket it could take by its `H_nominal`, its kinds and the ticket's pin has been eligible as long. It asks what the host is for, not what it reports free: a host at `H=0` offers nothing and opens no `slot-unfilled` |
/// | `host-closed(<h>)` | h is `DRAINING` and not `STALE`, its polls have held no job for more than 60 minutes, and a `WAITING` ticket it could take has been eligible as long: a host someone forgot to open |
/// | `fixed-ports-taken(<id>)` | a `WAITING` ticket has been eligible for more than 2 hours, and on every ACTIVE host (the pinned one, when pinned) that could take it a job with the same fixed ports runs or is offered (temper#604) |
/// | `side-by-side-overdue` | `now - cutover_started_at > 24 h` and a host of the terms list has not moved (no epoch, or `v1-present`) |
///
/// `owner-gate-open` is local to the Mac and printed by the CLI, not here. MARKED GUESS: a local alarm carries its host as
/// the subject (§9 writes only `v1-present(h)` so), and a retired host's last report opens nothing.
public sealed interface Alarms {
    String OFFER_REFUSED = "offer-refused";
    String BUDGET_EXCEEDS_FLEET = "budget-exceeds-fleet";
    /// #550: the ticket waits for a host that runs its kind, not for memory. The subject names the ticket and the kind.
    String NO_HOST_RUNS_KIND = "no-host-runs-kind";
    /// #565: the ticket waits for a mirror, not for memory. The subject names the ticket and the repository.
    String NO_HOST_HOLDS_REPOSITORY = "no-host-holds-repository";
    String HOST_STALE = "host-stale";
    String REVOKED_HELD = "revoked-held";
    /// The name an agent lists in `local_alarms[]` when its OOM-window read failed (C-S2-ALARM-INTEG, MARKED GUESS: the protocol
    /// has no dedicated field and S2 names no alarm for it, so the name is the controller's).
    String WINDOW_UNREADABLE = "window-unreadable";
    /// The name an agent lists in `local_alarms[]` when it could not read its headroom (a cgroup file it measures is unreadable): the poll still
    /// arrives (liveness), with `h = 0` and `free = 0`, and the host offers nothing until a poll that lists no such alarm (`Host.headroomUnknown`).
    /// MARKED GUESS: no dedicated protocol field, the name is the controller's as `window-unreadable`'s is; a field would settle it.
    String HEADROOM_UNKNOWN = "headroom-unknown";
    String V1_PRESENT = "v1-present";
    /// The agent's local alarm of that name has a host as its subject; the controller's own is about the ticket (RP-B).
    String UPLOAD_REFUSED = "upload-refused";
    /// RP-B (delta-log-laneclose 1.1): a later `sealed[]` named a hash other than the ticket's `sealed_hash`; the first one stays.
    String SEALED_HASH_CONFLICT = "sealed-hash-conflict";
    String SIDE_BY_SIDE_OVERDUE = "side-by-side-overdue";
    /// #538 (C-T538): a re-book sealed with an infrastructure cause again: final, no third try. The subject names both tickets, `<original>,<re-book>`.
    String REBOOK_EXHAUSTED = "rebook-exhausted";
    /// #538 (C-T538 ruling 2026-12-22): a disk seal with no other ACTIVE host: no re-book is made and the seal is final. The subject is the ticket.
    String REBOOK_NO_HOST = "rebook-no-host";
    /// #556: a ticket row this release cannot decode. The subject is the ticket; the alarm goes when a read decodes the row again.
    String TICKET_UNREADABLE = "ticket-unreadable";
    /// #576: the controller switched the learned booking off itself; open until an admin sets the mode again. The subject is the cause.
    String BOOKING_SWITCHED_OFF = "booking-switched-off";
    /// C-QUEUE-CONVOY (v2), lead call: a free slot and an eligible waiter that the polls have not joined for more than the bound. The slot's age is a stored
    /// time, `Report.releasedAt` (the controller's time of the poll that first showed `free` above the report before it); a ticket that returned to `WAITING`
    /// is eligible from its return (`Ticket.eligibleSince`), and tickets behind a reservation from its lift (`Report.reservedAt`), so neither flashes the alarm.
    String SLOT_UNFILLED = "slot-unfilled";
    Duration SLOT_UNFILLED_BOUND = Duration.ofSeconds(30);
    /// CTO order 2026-12-24: a host that takes no work while work waits for it, whatever the reason (a reserve that stays low, a drift, a rule that offers nothing).
    /// MARKED GUESS: a re-book does not open it on the host it avoids, though it may go there when no other host is left.
    String HOST_IDLE = "host-idle";
    Duration HOST_IDLE_BOUND = Duration.ofMinutes(10);
    /// A host that was drained, is empty and was not opened again while work waits for it. MARKED GUESS: 60 minutes, more than an update of a host takes (about 45).
    String HOST_CLOSED = "host-closed";
    Duration HOST_CLOSED_BOUND = Duration.ofMinutes(60);
    /// temper#604: the ticket waits for ports, not for memory. MARKED GUESS: 2 hours, longer than one run of the module with fixed ports, so a normal wait behind one is not named.
    String FIXED_PORTS_TAKEN = "fixed-ports-taken";
    Duration FIXED_PORTS_BOUND = Duration.ofHours(2);
    /// Q12's bound (M3).
    Duration SIDE_BY_SIDE_BOUND = Duration.ofHours(24);

    /// `tickets` are the queue's rows and the `RUNNING` ones (the lazy rows are applied here first); `termsHosts` the hosts of the terms list.
    static List<Alarm> list(List<Ticket> tickets,
                            Fleet fleet,
                            Option<UtcInstant> cutoverStartedAt,
                            List<HostName> termsHosts,
                            ReadClock clock) {
        var waiting = tickets.stream().map(ticket -> ticket.lapsed(clock)).filter(Ticket::isWaiting).toList();

        return Stream.of(offerRefused(waiting),
                         noHostRunsKind(waiting, fleet),
                         noHostHoldsRepository(waiting, fleet),
                         budgetExceedsFleet(waiting, fleet),
                         hostStale(fleet, clock),
                         slotUnfilled(tickets, fleet, clock),
                         hostIdle(waiting, fleet, clock),
                         hostClosed(waiting, fleet, clock),
                         fixedPortsTaken(waiting, tickets, fleet, clock),
                         local(fleet),
                         revokedHeld(fleet),
                         sideBySideOverdue(fleet, cutoverStartedAt, termsHosts, clock))
                     .flatMap(List::stream)
                     .distinct()
                     .toList();
    }

    /// `refused` are the tickets whose last upload was refused and that are not `INGESTED` (the slice reads them; a stored record closes the alarm).
    static List<Alarm> uploadRefused(List<TicketId> refused) {
        return refused.stream()
                      .map(id -> Alarm.about(UPLOAD_REFUSED,
                                             id.text()))
                      .toList();
    }

    /// `exhausted` are the re-books that sealed with a re-bookable cause (the slice reads them), each as the pair of its original and itself.
    static List<Alarm> rebookExhausted(List<RebookPair> exhausted) {
        return exhausted.stream()
                        .map(pair -> Alarm.about(REBOOK_EXHAUSTED,
                                                 pair.of().text() + "," + pair.rebook().text()))
                        .toList();
    }

    /// `stranded` are the tickets that sealed on a full disk with no other host to go to (the slice reads them).
    static List<Alarm> rebookNoHost(List<TicketId> stranded) {
        return stranded.stream()
                       .map(id -> Alarm.about(REBOOK_NO_HOST,
                                              id.text()))
                       .toList();
    }

    /// `ids` are the ticket rows the reading slice met and could not decode. Plain text: an unreadable row's id is not parsed.
    static List<Alarm> ticketUnreadable(List<String> ids) {
        return ids.stream()
                  .map(id -> Alarm.about(TICKET_UNREADABLE, id))
                  .toList();
    }

    /// `cause` is why the controller switched the learned booking off (the slice reads it), none while it did not.
    static List<Alarm> bookingSwitchedOff(Option<String> cause) {
        return cause.stream()
                    .map(why -> Alarm.about(BOOKING_SWITCHED_OFF, why))
                    .toList();
    }

    /// A re-book and the ticket it replaced.
    record RebookPair(TicketId of, TicketId rebook) {
        public static RebookPair rebookPair(TicketId of, TicketId rebook) {
            return new RebookPair(of, rebook);
        }
    }

    /// `conflicted` are the tickets with a recorded conflicting statement (the slice reads them).
    static List<Alarm> sealedHashConflict(List<TicketId> conflicted) {
        return conflicted.stream()
                         .map(id -> Alarm.about(SEALED_HASH_CONFLICT,
                                                id.text()))
                         .toList();
    }

    private static List<Alarm> offerRefused(List<Ticket> waiting) {
        return waiting.stream()
                      .filter(ticket -> ticket.state() instanceof Waiting(var refusal, _) && refusal.isPresent())
                      .map(Alarms::refusedAlarm)
                      .toList();
    }

    /// The alarm of a refused offer names the id; a refusal the agent could not avoid (`agent-failed`, C-POLL-ISOLATE-A) also carries the
    /// agent's reason, because the id alone does not say it is the agent's step that failed.
    private static Alarm refusedAlarm(Ticket ticket) {
        return Alarm.about(OFFER_REFUSED,
                           ticket.state() instanceof Waiting(var refusal, _) && refusal.filter(RefusalReason.AGENT_FAILED.text()::equals)
                                                                                       .isPresent()
                           ? ticket.id()
                                   .text() + ": " + RefusalReason.AGENT_FAILED.text()
                           : ticket.id()
                                   .text());
    }

    private static List<Alarm> noHostRunsKind(List<Ticket> waiting, Fleet fleet) {
        return waiting.stream()
                      .filter(ticket -> Admission.noHostRunsKind(ticket, fleet))
                      .map(ticket -> Alarm.about(NO_HOST_RUNS_KIND,
                                                 ticket.id().text() + ": " + ticket.submission().spec().kind().text()))
                      .toList();
    }

    private static List<Alarm> noHostHoldsRepository(List<Ticket> waiting, Fleet fleet) {
        return waiting.stream()
                      .filter(ticket -> Admission.noHostHoldsRepository(ticket, fleet))
                      .map(ticket -> Alarm.about(NO_HOST_HOLDS_REPOSITORY,
                                                 ticket.id().text() + ": " + ticket.submission().spec().repo()))
                      .toList();
    }

    private static List<Alarm> budgetExceedsFleet(List<Ticket> waiting, Fleet fleet) {
        return waiting.stream()
                      .filter(ticket -> !Admission.noHostRunsKind(ticket, fleet))
                      .filter(ticket -> Admission.exceedsFleet(ticket, fleet))
                      .map(ticket -> Alarm.about(BUDGET_EXCEEDS_FLEET,
                                                 ticket.id().text()))
                      .toList();
    }

    private static List<Alarm> hostStale(Fleet fleet, ReadClock clock) {
        return fleet.hosts()
                    .stream()
                    .filter(host -> HostSilence.stale(host, clock))
                    .map(host -> Alarm.about(HOST_STALE,
                                             host.name().text()))
                    .toList();
    }

    /// The granting rule is asked, not copied: the alarm cannot drift from `Admission.offers` (the reservation, the pin and the budget are its own, and so is what the jobs of
    /// another host count for).
    private static List<Alarm> slotUnfilled(List<Ticket> tickets, Fleet fleet, ReadClock clock) {
        return fleet.hosts()
                    .stream()
                    .filter(host -> host.state() == HostState.ACTIVE)
                    .filter(host -> host.report()
                                        .filter(report -> report.free() > 0)
                                        .isPresent())
                    .filter(host -> freeSince(tickets, fleet, host, clock).filter(since -> clock.pastBy(since,
                                                                                                        SLOT_UNFILLED_BOUND))
                                             .isPresent())
                    .map(host -> Alarm.about(SLOT_UNFILLED,
                                             host.name().text()))
                    .toList();
    }

    /// `max(the host's latest slot release, the host's latest reserved poll, the earliest eligible_since of the tickets the rule would offer it now)`; none when
    /// the rule offers it nothing. A ticket's eligibility starts at its enqueue, its requeue, or the lift of a reservation that held the host (C-V277-R1).
    private static Option<UtcInstant> freeSince(List<Ticket> queue, Fleet fleet, Host host, ReadClock clock) {
        var offered = Admission.offers(queue,
                                       fleet,
                                       host.name(),
                                       clock)
                               .offers()
                               .stream()
                               .map(offer -> offer.id())
                               .toList();
        var eligible = queue.stream()
                            .filter(ticket -> offered.contains(ticket.id()))
                            .map(Ticket::eligibleSince)
                            .min(Comparator.comparing(UtcInstant::value));

        return Option.from(eligible).map(waited -> host.report()
                                                       .map(report -> later(report.reservedAt().or(waited),
                                                                            later(report.releasedAt().or(waited),
                                                                                  waited)))
                                                       .or(waited));
    }

    private static UtcInstant later(UtcInstant first, UtcInstant second) {
        return first.value()
                    .isAfter(second.value())
               ? first
               : second;
    }

    private static List<Alarm> hostIdle(List<Ticket> waiting, Fleet fleet, ReadClock clock) {
        return emptyBesideWork(HOST_IDLE, HostState.ACTIVE, HOST_IDLE_BOUND, waiting, fleet, clock);
    }

    private static List<Alarm> hostClosed(List<Ticket> waiting, Fleet fleet, ReadClock clock) {
        return emptyBesideWork(HOST_CLOSED, HostState.DRAINING, HOST_CLOSED_BOUND, waiting, fleet, clock);
    }

    /// The hosts in `state` that polled and held no job for longer than `bound`, while a ticket they could take was eligible as long.
    private static List<Alarm> emptyBesideWork(String name,
                                               HostState state,
                                               Duration bound,
                                               List<Ticket> waiting,
                                               Fleet fleet,
                                               ReadClock clock) {
        var overdue = waiting.stream().filter(ticket -> clock.pastBy(ticket.eligibleSince(), bound)).toList();

        return fleet.hosts()
                    .stream()
                    .filter(host -> host.state() == state)
                    .filter(host -> !HostSilence.stale(host, clock))
                    .filter(host -> host.report()
                                        .flatMap(Report::idleSince)
                                        .filter(since -> clock.pastBy(since, bound))
                                        .isPresent())
                    .filter(host -> overdue.stream()
                                           .anyMatch(ticket -> takes(host, ticket)))
                    .map(host -> Alarm.about(name,
                                             host.name().text()))
                    .toList();
    }

    private static List<Alarm> fixedPortsTaken(List<Ticket> waiting,
                                               List<Ticket> tickets,
                                               Fleet fleet,
                                               ReadClock clock) {
        return waiting.stream()
                      .filter(ticket -> clock.pastBy(ticket.eligibleSince(),
                                                     FIXED_PORTS_BOUND))
                      .filter(ticket -> portsTakenEverywhere(ticket, tickets, fleet, clock))
                      .map(ticket -> Alarm.about(FIXED_PORTS_TAKEN,
                                                 ticket.id().text()))
                      .toList();
    }

    /// The host a re-book avoids counts here: with the ports taken on every other one, it is the host that takes the ticket.
    private static boolean portsTakenEverywhere(Ticket ticket, List<Ticket> tickets, Fleet fleet, ReadClock clock) {
        var hosts = fleet.hosts()
                         .stream()
                         .filter(ticket::waitsFor)
                         .filter(host -> !HostSilence.stale(host, clock))
                         .filter(host -> couldTake(host, ticket))
                         .toList();

        return ! hosts.isEmpty() && hosts.stream()
                                         .noneMatch(host -> Admission.Field.portsFree(ticket,
                                                                                      host,
                                                                                      tickets.stream()));
    }

    private static boolean takes(Host host, Ticket ticket) {
        return couldTake(host, ticket) && !ticket.submission()
                                                 .avoids(host.name());
    }

    private static boolean couldTake(Host host, Ticket ticket) {
        return ticket.runnableOn(host)
               && !ticket.submission()
                         .pinnedElsewhere(host.name())
               && ticket.submission()
                        .budget() <= host.capacity();
    }

    private static List<Alarm> local(Fleet fleet) {
        return liveReports(fleet).flatMap(host -> host.report()
                                                      .stream()
                                                      .flatMap(report -> report.localAlarms()
                                                                               .stream())
                                                      .map(name -> Alarm.about(name,
                                                                               host.name().text())))
                          .toList();
    }

    private static List<Alarm> revokedHeld(Fleet fleet) {
        return liveReports(fleet).flatMap(host -> host.report()
                                                      .stream())
                          .flatMap(report -> report.revokedHeld()
                                                   .stream())
                          .map(id -> Alarm.about(REVOKED_HELD,
                                                 id.text()))
                          .toList();
    }

    private static List<Alarm> sideBySideOverdue(Fleet fleet,
                                                 Option<UtcInstant> cutoverStartedAt,
                                                 List<HostName> termsHosts,
                                                 ReadClock clock) {
        return cutoverStartedAt.filter(started -> clock.pastBy(started, SIDE_BY_SIDE_BOUND))
                               .filter(_ -> termsHosts.stream()
                                                      .anyMatch(name -> unmoved(name, fleet)))
                               .map(_ -> List.of(Alarm.fleetWide(SIDE_BY_SIDE_OVERDUE)))
                               .or(List.of());
    }

    /// A host of the terms list has completed its move when it has an epoch and its agent reports no `v1-present`.
    private static boolean unmoved(HostName name, Fleet fleet) {
        return fleet.host(name)
                    .filter(host -> host.epoch()
                                        .isPresent())
                    .filter(host -> host.report()
                                        .filter(report -> report.localAlarms()
                                                                .contains(V1_PRESENT))
                                        .isEmpty())
                    .isEmpty();
    }

    private static Stream<Host> liveReports(Fleet fleet) {
        return fleet.hosts()
                    .stream()
                    .filter(host -> host.state()
                                        .live());
    }

    record unused() implements Alarms {}
}
