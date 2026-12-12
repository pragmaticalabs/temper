package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.controller.ReadClock;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.temperd.rows.ControllerClock;
import org.pragmatica.temper.v2.temperd.rows.TicketRows;


/// #329 (v331 N2, CTO): the backstop's seal is WRITTEN, not only derived on read. Terra has no schedules (see [Retention]), so a poll of any host is the controller's tick: after the
/// poll's own transaction, every `RUNNING` row the controller's lapse (`Ticket.lapsed`) now reads as sealed is written as the lapse reads it, whichever host holds it. A host that never
/// polls again therefore ends in a stored `LOST(host-unsealed)`, which every reader of the raw row (a late upload, a retire) then finds terminal. The rows are claimed
/// `FOR UPDATE SKIP LOCKED` in one transaction (a row another transaction holds is that transaction's, a poll of its own host writes the same lapse). MARKED GUESS: reading every `RUNNING`
/// row at every poll is cheap (a row per busy slot; `tickets_open_host` covers the state) and settles by the measured poll latency.
/// FER (degrade forward): a failed sweep is absorbed, so the poll that triggered it is still answered; the transaction rolls back whole and the next poll sweeps again. What this earns:
/// the stored seal is late by the polls it failed, never skipped, and a failing sweep never fails a poll. Pinned by
/// `UnsealedRowSealedAtAnyPollHttpTest.aSweepThatFails_doesNotFailThePoll`. A row that cannot be decoded fails the whole sweep (the poll's own read of it fails the same way).
sealed interface UnsealedSweep {
    String RUNNING = TicketRows.SELECT_ROWS + " WHERE t.state = 'RUNNING' ORDER BY t.id FOR UPDATE SKIP LOCKED";

    static Promise<Unit> atPoll(SqlConnector connector) {
        return connector.transactional(UnsealedSweep::sweep)
                        .recover(_ -> Unit.unit());
    }

    private static Promise<Unit> sweep(SqlConnector tx) {
        return ControllerClock.read()
                              .async()
                              .flatMap(clock -> tx.queryList(RUNNING, TicketRows::ticket)
                                                  .flatMap(rows -> lapsed(tx, rows, clock)));
    }

    private static Promise<Unit> lapsed(SqlConnector tx, List<Ticket> rows, ReadClock clock) {
        return rows.stream()
                   .map(row -> row.lapsed(clock))
                   .filter(row -> !(row.state() instanceof Running))
                   .map(row -> written(tx, row))
                   .reduce(Promise.success(Unit.unit()),
                           (left, right) -> left.flatMap(_ -> right));
    }

    private static Promise<Unit> written(SqlConnector tx, Ticket row) {
        return TicketRows.stateParameters(row)
                         .async()
                         .flatMap(parameters -> tx.update(TicketRows.UPDATE_STATE, parameters))
                         .map(_ -> Unit.unit());
    }

    record unused() implements UnsealedSweep {}
}
