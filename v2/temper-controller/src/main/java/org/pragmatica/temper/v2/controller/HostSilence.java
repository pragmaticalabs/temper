package org.pragmatica.temper.v2.controller;

import java.time.Duration;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// IB5: host silence is derived, and every reader reads it through this one function. A host is silent when it has not polled
/// within `T` of `silent_from = max(last_poll, controller_started_at)`, so a controller restart never makes a host silent by
/// itself. The cause comes from the order of two times (§5.3): `tunnel-down` if the last tunnel event is newer than the last
/// poll, else `agent-silent` (a host with no tunnel, bigboy, is always `agent-silent`).
///
/// The readers (IB5's table) and the function each calls:
///
/// | Reader | Here |
/// |---|---|
/// | dedup (VR8) | `Dedup.target` skips a ticket whose `ticketSilence` is present |
/// | alarms (§9) | `Alarms.list` opens `host-stale(h)` while `stale(h)` |
/// | `temper show`, `temper queue` | `displayState` reads `RUNNING(host-silent: <cause>)` |
/// | reservation and offers (AD4) | `Admission.offers` uses only hosts that are `offerable` |
/// | `temper wait` | the CLI's, at its deadline, from the displayed state (§10.3) |
/// | the ticket's own state | none: no function here seals on silence; a row past the backstop bound reads `OVERDUE(host-silent)` (`Ticket.overdue`), written `LOST` only by a transaction on it |
public sealed interface HostSilence {
    /// `T` = 60 s; the same number derives `STALE` (§3.2).
    Duration T = Duration.ofSeconds(60);

    /// The one derivation: `some(cause)` when the host is silent at `clock.now()`.
    static Option<SilenceCause> silence(Host host, ReadClock clock) {
        return clock.pastBy(silentFrom(host, clock), T)
               ? Option.some(cause(host))
               : Option.none();
    }

    /// `STALE`: a live host (ACTIVE or DRAINING) that is silent.
    static boolean stale(Host host, ReadClock clock) {
        return host.state()
                   .live() && silence(host, clock).isPresent();
    }

    /// Reservation and offers: an ACTIVE host, or a DRAINING one (the walk gives it only the tickets pinned to it, [Ticket#waitsFor]), that is not `STALE`, has a live epoch, does not report an unreadable OOM window
    /// (C-S2-ALARM-INTEG: the admission refusal that goes with the `window-unreadable(h)` alarm) and does not report an unknown headroom
    /// (the same refusal for `headroom-unknown(h)`: an `--exclusive` ticket needs no `free`, and it must not land on a host whose capacity is unread).
    static boolean offerable(Host host, ReadClock clock) {
        return host.state()
                   .live()
               && host.liveEpoch()
                      .isPresent()
               && silence(host, clock).isEmpty()
               && !host.windowUnreadable()
               && !host.headroomUnknown();
    }

    /// `RUNNING(host-silent: <cause>)` of a ticket: its lease's host is silent. A ticket that is not `RUNNING` is never
    /// host-silent; a lease whose host row is missing has no derived state (MARKED GUESS: the rows are one table's, so it
    /// does not happen).
    static Option<SilenceCause> ticketSilence(Ticket ticket, Fleet fleet, ReadClock clock) {
        return ticket.state() instanceof Running running
               ? fleet.host(running.host())
                      .flatMap(host -> silence(host, clock))
               : Option.none();
    }

    /// What `temper show` and `temper queue` print for a ticket.
    static String displayState(Ticket ticket, Fleet fleet, ReadClock clock) {
        return ticket.overdue(clock)
               ? Verdict.Overdue.overdue().text()
               : silentOrState(ticket, fleet, clock);
    }

    private static String silentOrState(Ticket ticket, Fleet fleet, ReadClock clock) {
        return ticketSilence(ticket, fleet, clock).map(cause -> Verdict.Running.running(cause.text()).text())
                            .or(() -> ticket.state()
                                            .text());
    }

    private static UtcInstant silentFrom(Host host, ReadClock clock) {
        return host.lastPoll()
                   .filter(polled -> polled.value()
                                           .isAfter(clock.startedAt().value()))
                   .or(clock.startedAt());
    }

    private static SilenceCause cause(Host host) {
        return host.tunnel()
                   .filter(event -> tunnelNewer(event,
                                                host.lastPoll()))
                   .map(_ -> SilenceCause.TUNNEL_DOWN)
                   .or(SilenceCause.AGENT_SILENT);
    }

    private static boolean tunnelNewer(TunnelEvent event, Option<UtcInstant> lastPoll) {
        return lastPoll.filter(polled -> !event.at()
                                               .value()
                                               .isAfter(polled.value()))
                       .isEmpty();
    }

    record unused() implements HostSilence {}
}
