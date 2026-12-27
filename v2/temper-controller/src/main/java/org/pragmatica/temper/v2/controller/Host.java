package org.pragmatica.temper.v2.controller;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.ControllerError.HostTransitionRefused;
import org.pragmatica.temper.v2.controller.ControllerError.OverbookBelowFloor;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// One `hosts` row and its table (§3.2). `epoch` is the latest epoch issued to the host; it is live only while the state is
/// `ACTIVE` or `DRAINING`, and a readmit issues the next one at the host's next poll, so an epoch number is never reused.
/// `hNominal` is `H_nominal = Q - A` (AD4, §4.3): the poll of S1's protocol does not carry it (it arrives with T2), so it is an
/// explicit field the Fleet slice writes (MARKED: not from `PollBody`). It is fixed by the first poll that knows the headroom: a first poll that lists
/// `headroom-unknown` stores 0, and 0 means "not yet known" (MARKED GUESS: no host has `Q - A = 0` in service), so the first poll that does not list it
/// sets it (`reported`); once set it never moves.
public record Host(HostName name,
                   HostState state,
                   long hNominal,
                   Option<Long> epoch,
                   Option<UtcInstant> lastPoll,
                   Option<TunnelEvent> tunnel,
                   Option<Report> report,
                   Option<Overbook> overbook,
                   boolean smallSlot,
                   Option<Long> memoryLimit) {
    /// A host that is not overbooked, which is what every host is until an operator says otherwise.
    public static Host host(HostName name,
                            HostState state,
                            long hNominal,
                            Option<Long> epoch,
                            Option<UtcInstant> lastPoll,
                            Option<TunnelEvent> tunnel,
                            Option<Report> report) {
        return new Host(name, state, hNominal, epoch, lastPoll, tunnel, report, Option.none(), false, Option.none());
    }

    /// A host the fleet knows and that has never polled.
    public static Host newHost(HostName name, long hNominal) {
        return new Host(name,
                        HostState.NEW,
                        hNominal,
                        Option.none(),
                        Option.none(),
                        Option.none(),
                        Option.none(),
                        Option.none(),
                        false,
                        Option.none());
    }

    /// The host side of a poll: `RETIRED` answers `410`; `NEW` turns `DRAINING` with the next epoch, so a host gets
    /// no job before an operator checked it and opens it with `undrain` (temper#603); any other is admitted as is.
    public HostPoll polled() {
        return switch (state) {
            case RETIRED -> HostPoll.Gone.gone(this);
            case NEW -> admittedWithNewEpoch();
            case ACTIVE, DRAINING -> HostPoll.Admitted.admitted(this, Option.none());
        };
    }

    /// C-S2-ALARM-INTEG: the host's latest poll lists an unreadable OOM window, so no run's verdict can be trusted there.
    public boolean windowUnreadable() {
        return report.filter(last -> last.localAlarms()
                                         .contains(Alarms.WINDOW_UNREADABLE))
                     .isPresent();
    }

    /// The host's latest poll lists `headroom-unknown`: the agent could not read its headroom, so the host has no capacity to place anything on.
    public boolean headroomUnknown() {
        return report.filter(last -> last.localAlarms()
                                         .contains(Alarms.HEADROOM_UNKNOWN))
                     .isPresent();
    }

    /// The fields the poll writes (§3.2): `last_poll` and what the controller's functions read of the report.
    public Host reported(PollBody poll, Statement statement, UtcInstant at) {
        return new Host(name,
                        state,
                        nominalAfter(poll),
                        epoch,
                        Option.some(at),
                        tunnel,
                        Option.some(released(Report.report(poll.h(),
                                                           poll.free(),
                                                           poll.localAlarms(),
                                                           statement.revokedHeld(),
                                                           report,
                                                           at,
                                                           poll.agentVersion())).withKinds(poll.kinds())
                                            .withIdleSince(idleAfter(poll, at))
                                            .withMirrors(poll.mirrors())
                                            .withSlotFree(poll.slotFree())),
                        overbook,
                        smallSlot,
                        memoryLimit);
    }

    /// The free of an overbooked host rises with its really free memory, no job ended: such a rise is no release, or it would mute `slot-unfilled` at every poll (O-1224).
    /// MARKED GUESS: a real release is not told apart either, so the slot is as old as the first report; the ticket's own waiting time then opens the alarm.
    private Report released(Report next) {
        return overbook.map(_ -> next.keepingRelease(report))
                       .or(next);
    }

    /// `Report.idleSince` as this poll leaves it. A drain or an undrain clears it (`withState`), so it never spans two states: an opened host is not idle for the time it was closed. Polls
    /// further apart than the silence bound start it again, because nobody saw what the host did between them (a controller update would else open the alarm at once).
    private Option<UtcInstant> idleAfter(PollBody poll, UtcInstant at) {
        return state.live() && poll.accepted()
                                   .isEmpty() && poll.held()
                                                     .isEmpty()
               ? Option.some(lastPoll.filter(last -> !last.value()
                                                          .plus(HostSilence.T)
                                                          .isBefore(at.value()))
                                     .flatMap(_ -> report.flatMap(Report::idleSince))
                                     .or(at))
               : Option.none();
    }

    /// Whether the host's latest poll had an empty book. The free of an overbooked host does not say it: it is above `H` with an empty book and can be `H` beside a job,
    /// so there the poll must also have held no job (O-1224).
    public boolean bookEmpty() {
        return report.filter(last -> overbook.isPresent()
                                     ? last.free() >= last.h() && last.idleSince()
                                                                      .isPresent()
                                     : last.bookEmpty())
                     .isPresent();
    }

    /// Whether the host is overbooked and its latest poll was held by a reservation.
    public boolean reservingOverbooked() {
        return overbook.isPresent() && report.filter(Report::reserving)
                                             .isPresent();
    }

    /// The agent version of the host's latest poll; none for a host that never polled or whose report was stored before the version was kept (#352).
    public Option<String> agentVersion() {
        return report.flatMap(Report::agentVersion);
    }

    /// Whether the host's agent runs `kind` (#550): an announced kind only when the host's latest poll named it, any other always, so a host whose agent names no kinds keeps every kind it had.
    public boolean runs(JobKind kind) {
        return ! kind.announced() || report.filter(last -> last.names(kind))
                                           .isPresent();
    }

    /// Whether a job of `spec` fits what the host's agent can do: it runs the kind and holds the repository. Every placement asks this one question.
    public boolean builds(Spec spec) {
        return runs(spec.kind()) && holds(spec.repo());
    }

    /// Whether the host's agent holds a mirror of `repository`, compared without case (#565). An agent that reports no list is taken to hold every repository.
    public boolean holds(String repository) {
        return report.flatMap(Report::mirrors)
                     .filter(names -> names.stream()
                                           .noneMatch(repository::equalsIgnoreCase))
                     .isEmpty();
    }

    /// This host with what `poll` says of its agent (version, kinds, mirrors): what a refusal in that same poll is judged at.
    public Host asPolled(PollBody poll) {
        return new Host(name,
                        state,
                        hNominal,
                        epoch,
                        lastPoll,
                        tunnel,
                        report.map(last -> last.withAgentVersion(poll.agentVersion())
                                               .withKinds(poll.kinds())
                                               .withMirrors(poll.mirrors())),
                        overbook,
                        smallSlot,
                        memoryLimit);
    }

    private long nominalAfter(PollBody poll) {
        return hNominal == 0 && !poll.localAlarms()
                                     .contains(Alarms.HEADROOM_UNKNOWN)
               ? poll.h()
               : hNominal;
    }

    /// This poll found a reservation that holds the host: the report keeps `at` as `reservedAt`.
    public Host reserved(UtcInstant at) {
        return new Host(name,
                        state,
                        hNominal,
                        epoch,
                        lastPoll,
                        tunnel,
                        report.map(last -> last.reservedAt(at)),
                        overbook,
                        smallSlot,
                        memoryLimit);
    }

    /// This poll found no reservation holding the host: if the poll before was held, `at` is when the lift is observed.
    public Host unreserved(UtcInstant at) {
        return new Host(name,
                        state,
                        hNominal,
                        epoch,
                        lastPoll,
                        tunnel,
                        report.map(last -> last.unreserved(at)),
                        overbook,
                        smallSlot,
                        memoryLimit);
    }

    /// `POST /api/v1/hosts/{h}/tunnel`.
    public Host withTunnel(TunnelEvent event) {
        return new Host(name,
                        state,
                        hNominal,
                        epoch,
                        lastPoll,
                        Option.some(event),
                        report,
                        overbook,
                        smallSlot,
                        memoryLimit);
    }

    /// O-1224: this host with the pair as its row holds it; the bounds and the floor were judged when it was set.
    public Host withOverbook(Option<Overbook> pair) {
        return new Host(name, state, hNominal, epoch, lastPoll, tunnel, report, pair, smallSlot, memoryLimit);
    }

    /// temper#624: the operator's switch for the one extra slot for a small job; off until it is turned on.
    public Host withSmallSlot(boolean on) {
        return new Host(name, state, hNominal, epoch, lastPoll, tunnel, report, overbook, on, memoryLimit);
    }

    /// The operator's bound of this host's `H`, in bytes: the lower of the two counts as its `H`, for overbooking too; none: `H` alone decides.
    public Host withMemoryLimit(Option<Long> bytes) {
        return new Host(name, state, hNominal, epoch, lastPoll, tunnel, report, overbook, smallSlot, bytes);
    }

    /// The largest job this host can take when it is empty.
    public long capacity() {
        return Math.min(hNominal, memoryLimit.or(Long.MAX_VALUE));
    }

    /// `temper admin overbook h percent jobs`: refused below the floor, and for a host whose memory is not known yet (`hNominal` 0).
    public Result<Host> overbooked(Overbook pair) {
        return hNominal >= Overbook.FLOOR
               ? Result.success(withOverbook(Option.some(pair)))
               : OverbookBelowFloor.overbookBelowFloor(name, hNominal).result();
    }

    /// `temper host drain h`: `ACTIVE -> DRAINING` (no offers but of tickets pinned to it).
    public Result<Host> drained() {
        return transition(HostState.ACTIVE, HostState.DRAINING, "drain");
    }

    /// `temper host undrain h`: `DRAINING -> ACTIVE`.
    public Result<Host> undrained() {
        return transition(HostState.DRAINING, HostState.ACTIVE, "undrain");
    }

    /// `temper host retire h`: `ACTIVE`/`DRAINING -> RETIRED`, the epoch revoked. Its `RUNNING` tickets seal
    /// `LOST(host-retired)` in the same transaction (`Ticket.retiredFrom`).
    public Result<Host> retired() {
        return state.live()
               ? Result.success(withState(HostState.RETIRED))
               : HostTransitionRefused.hostTransitionRefused(name, "retire").result();
    }

    /// `temper host readmit h`: `RETIRED -> NEW`; the next poll issues a new epoch and leaves the host closed (`DRAINING`).
    public Result<Host> readmitted() {
        return transition(HostState.RETIRED, HostState.NEW, "readmit");
    }

    /// The epoch the host's tickets may run on: none unless the state is live.
    public Option<Long> liveEpoch() {
        return epoch.filter(_ -> state.live());
    }

    private HostPoll admittedWithNewEpoch() {
        var next = epoch.map(issued -> issued + 1).or(1L);

        return HostPoll.Admitted.admitted(new Host(name,
                                                   HostState.DRAINING,
                                                   hNominal,
                                                   Option.some(next),
                                                   lastPoll,
                                                   tunnel,
                                                   report,
                                                   overbook,
                                                   smallSlot,
                                                   memoryLimit),
                                          Option.some(next));
    }

    private Result<Host> transition(HostState from, HostState to, String verb) {
        return state == from
               ? Result.success(withState(to))
               : HostTransitionRefused.hostTransitionRefused(name, verb).result();
    }

    /// The idle time belongs to the state it was counted in, so it starts again here; `HostAct.UPDATE_STATE` clears the stored one.
    private Host withState(HostState next) {
        return new Host(name,
                        next,
                        hNominal,
                        epoch,
                        lastPoll,
                        tunnel,
                        report.map(last -> last.withIdleSince(Option.none())),
                        overbook,
                        smallSlot,
                        memoryLimit);
    }
}
