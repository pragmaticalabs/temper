package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.book.UnitIdentities;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// IB1 step 4, second half, for one ticket of `running[]`: the unit is started once. `running[]` names the same ids on every poll, so
/// a ticket whose `unit.json` is there is already started and nothing runs (the start is idempotent), and one whose record is durable is over and is never
/// prepared again. Otherwise the job's first step is its workspace (TK3, C-SSTART-B2-SOURCE), prepared by `Preparations` OFF the poll thread (from the bundle the accept names, else from its sha, fetched into the mirror): the first poll to find the
/// ticket begins the preparation and returns, a later poll reads how it went, and never waits for it. A preparation still running leaves the ticket as it is; one made starts the unit with
/// the budget `b` and the spec of the ticket's `accept.json` (`UnitStarter`, which records the identity and proves the placement), in that workspace; one that failed is the seal sweep's
/// (`SealSweep` seals the ticket from the failure, in the poll that finds it). A ticket whose `accept.json` is absent or states no spec has nothing to prepare or
/// start with: its preparation is recorded as failed naming it, which the seal sweep seals terminal in the same poll (deterministic, no retry).
public record JobStart(TicketStore tickets,
                       UnitIdentities identities,
                       UnitStarter starter,
                       Preparations preparations,
                       TicketProbe probe,
                       Fn1<Result<String>, TicketId> confirm) {
    public JobStart(TicketStore tickets,
                    UnitIdentities identities,
                    UnitStarter starter,
                    Preparations preparations,
                    TicketProbe probe,
                    Fn1<Result<String>, TicketId> confirm) {
        this.tickets = tickets;
        this.identities = identities;
        this.starter = starter;
        this.preparations = preparations;
        this.probe = probe;
        this.confirm = confirm;
        Components.nonNull(this);
    }

    public static JobStart jobStart(TicketStore tickets,
                                    UnitIdentities identities,
                                    UnitStarter starter,
                                    Preparations preparations,
                                    TicketProbe probe,
                                    Fn1<Result<String>, TicketId> confirm) {
        return new JobStart(tickets, identities, starter, preparations, probe, confirm);
    }

    public Result<Unit> start(TicketId id) {
        return identities.find(id)
                         .flatMap(found -> found.isPresent()
                                           ? success(unit())
                                           : unstarted(id));
    }

    private Result<Unit> unstarted(TicketId id) {
        return tickets.sealed(id)
                      .flatMap(sealed -> sealed
                                         ? success(unit())
                                         : unsealed(id));
    }

    /// A record that is there without its durable marker (a kill between the two) is confirmed, and nothing is prepared.
    private Result<Unit> unsealed(TicketId id) {
        return tickets.recorded(id)
                      .flatMap(recorded -> recorded
                                           ? confirm.apply(id)
                                                    .mapToUnit()
                                           : prepared(id));
    }

    private Result<Unit> prepared(TicketId id) {
        return switch (preparations.state(id)) {
            case PrepareState.NotBegun _ -> begun(id);
            case PrepareState.Ready _ -> probed(id);
            case PrepareState.Pending _, PrepareState.Failed _ -> success(unit());
        };
    }

    /// The workspace is ready: a ticket with no accept is `launched`'s failure (`NoSpec`, as it was before the probe); otherwise the poll asks the ticket's docker probe to begin (a no-op once it has run or is running) and starts the unit once the outcome is there; the probe runs off the poll (`TicketProbe`), so until then the poll goes on.
    private Result<Unit> probed(TicketId id) {
        return tickets.accept(id)
                      .flatMap(found -> found.isPresent()
                                        ? probedAndLaunched(id)
                                        : launched(id));
    }

    private Result<Unit> probedAndLaunched(TicketId id) {
        return probe.begin(id)
                    .flatMap(probing -> probe.done(id))
                    .flatMap(done -> done
                                     ? launched(id).map(started -> preparations.forget(id))
                                     : success(unit()));
    }

    /// The ticket's start. A unit already there (temper#568) is picked up and nothing is prepared; while that read fails nothing is prepared either. Otherwise its accept is read; a ticket with one has its docker probe begun (#414: off the poll, recorded once with the ticket) and its preparation begun, one with none starts nothing.
    private Result<Unit> begun(TicketId id) {
        return starter.adopt(id)
                      .flatMap(found -> found.isPresent()
                                        ? success(unit())
                                        : accepted(id));
    }

    private Result<Unit> accepted(TicketId id) {
        return tickets.accept(id)
                      .flatMap(accept -> accept.map(record -> probing(id, record))
                                               .or(() -> rejected(id,
                                                                  UnitError.NoSpec.noSpec(id.value()))));
    }

    /// A ticket with an accept starts its probe (off the poll) and begins its preparation; one with none starts nothing.
    private Result<Unit> probing(TicketId id, AcceptRecord accept) {
        return probe.begin(id)
                    .flatMap(started -> sourced(id, accept));
    }

    /// An accept with no spec is the same on every try: the preparation is recorded as failed with that cause, and the seal sweep seals the ticket terminal in this poll (`PrepareExits`).
    private Result<Unit> rejected(TicketId id, UnitError cause) {
        return success(preparations.rejected(id, cause));
    }

    private Result<Unit> sourced(TicketId id, AcceptRecord accept) {
        return accept.spec()
                     .map(spec -> preparationOf(id, spec, accept))
                     .or(() -> rejected(id,
                                        UnitError.NoSpec.noSpec(id.value())));
    }

    /// #556: a stored spec is read whatever submit refuses, so it is checked here before anything is made of it.
    private Result<Unit> preparationOf(TicketId id, Spec spec, AcceptRecord accept) {
        return spec.commandChecked()
                   .fold(cause -> rejected(id,
                                           UnitError.CommandRefused.commandRefused(id.value(),
                                                                                   cause.message())),
                         checked -> preparations.begin(id,
                                                       checked,
                                                       accept.source()));
    }

    private Result<Unit> launched(TicketId id) {
        return tickets.accept(id)
                      .flatMap(accept -> accept.map(this::specified)
                                               .or(() -> UnitError.NoSpec.noSpec(id.value()).result()));
    }

    private Result<Unit> specified(AcceptRecord accept) {
        return accept.spec()
                     .map(spec -> started(accept, spec))
                     .or(() -> UnitError.NoSpec.noSpec(accept.id().value()).result());
    }

    /// The workspace may have been made before this agent knew a refusal (#556), so the launch checks too. A refused spec starts no
    /// unit and reports success, so the preparation is forgotten and the next poll records the refusal in `sourced`.
    private Result<Unit> started(AcceptRecord accept, Spec spec) {
        return spec.commandChecked()
                   .fold(_ -> success(unit()),
                         checked -> starter.start(accept.id(),
                                                  accept.b(),
                                                  checked,
                                                  accept.source())
                                           .mapToUnit());
    }
}
