package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.Retirement;
import org.pragmatica.temper.v2.agent.book.Revocation;
import org.pragmatica.temper.v2.agent.book.TicketCreation;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.unit.JobStart;
import org.pragmatica.temper.v2.agent.unit.SealSweep;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// What the production job book writes (S-START). `accept.json` is created once with the spec the offer carried; `grant.json` is
/// created once, at the grant, with the epoch, the answer's `answer_seq`, the budget and the window baseline read now (`RunWindow`); the
/// unit is started once (`JobStart`); `revoke` (`Revocation`) and `retire` (`Retirement`) drop a job and stop its unit; `discardOlderThan`
/// revokes the tickets that run under an older epoch (`EpochDiscard`); `sealEnded` seals and releases the units that have ended (`SealSweep`). `running[]` and the offers repeat on every poll, so each write is
/// idempotent: an `accept.json` that is there is kept (the book answers a held id from itself), a `grant.json` that is there is the grant
/// and keeps its baseline, a unit whose `unit.json` is there is not started again. `grant` is `none` only for an id that has no
/// `accept.json` (IB2 handles that id).
public record JobBookWriter(TicketStore tickets,
                            TicketCreation creation,
                            RunWindow window,
                            JobStart launch,
                            EpochDiscard discard,
                            Revocation revocation,
                            Retirement retirement,
                            SealSweep sweep) implements BookWriter {
    public JobBookWriter(TicketStore tickets,
                         TicketCreation creation,
                         RunWindow window,
                         JobStart launch,
                         EpochDiscard discard,
                         Revocation revocation,
                         Retirement retirement,
                         SealSweep sweep) {
        this.tickets = tickets;
        this.creation = creation;
        this.window = window;
        this.launch = launch;
        this.discard = discard;
        this.revocation = revocation;
        this.retirement = retirement;
        this.sweep = sweep;
        Components.nonNull(this);
    }

    public static JobBookWriter jobBookWriter(TicketStore tickets,
                                              TicketCreation creation,
                                              RunWindow window,
                                              JobStart launch,
                                              EpochDiscard discard,
                                              Revocation revocation,
                                              Retirement retirement,
                                              SealSweep sweep) {
        return new JobBookWriter(tickets, creation, window, launch, discard, revocation, retirement, sweep);
    }

    @Override
    public Result<Unit> accept(AcceptRecord record) {
        return tickets.accept(record.id())
                      .flatMap(held -> held.isPresent()
                                       ? success(unit())
                                       : BookStores.acceptText(record).flatMap(text -> creation.create(record.id(),
                                                                                                       BookPaths.ACCEPT,
                                                                                                       text)));
    }

    @Override
    public Result<Option<TicketId>> grant(TicketId id, long epoch, long answerSeq) {
        return tickets.accept(id)
                      .flatMap(held -> held.map(accept -> granted(accept, epoch, answerSeq))
                                           .or(() -> success(Option.<TicketId> none())));
    }

    private Result<Option<TicketId>> granted(AcceptRecord accept, long epoch, long answerSeq) {
        return tickets.grant(accept.id())
                      .flatMap(held -> held.isPresent()
                                       ? success(Option.some(accept.id()))
                                       : written(accept, epoch, answerSeq));
    }

    private Result<Option<TicketId>> written(AcceptRecord accept, long epoch, long answerSeq) {
        return window.grantText(epoch,
                                answerSeq,
                                accept.b())
                     .flatMap(text -> creation.create(accept.id(),
                                                      BookPaths.GRANT,
                                                      text))
                     .map(done -> Option.some(accept.id()));
    }

    @Override
    public Result<Unit> start(TicketId id) {
        return launch.start(id);
    }

    @Override
    public Result<Unit> revoke(TicketId id) {
        return revocation.revoke(id);
    }

    @Override
    public Result<Unit> discardOlderThan(long epoch) {
        return discard.olderThan(epoch);
    }

    @Override
    public Result<Unit> retire() {
        return retirement.retire();
    }

    @Override
    public Result<Unit> sealEnded(long epoch) {
        return sweep.sweep(epoch);
    }
}
