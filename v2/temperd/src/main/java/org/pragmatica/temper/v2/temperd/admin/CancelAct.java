package org.pragmatica.temper.v2.temperd.admin;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.ReadClock;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.protocol.admin.AdminAct;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.admin.Admin.Acted;
import org.pragmatica.temper.v2.temperd.admin.Admin.CancelCommand;
import org.pragmatica.temper.v2.temperd.admin.AdminError.BadRequest;
import org.pragmatica.temper.v2.temperd.admin.AdminError.NoSuchTicket;
import org.pragmatica.temper.v2.temperd.admin.AdminError.UnreadableTicket;
import org.pragmatica.temper.v2.temperd.rows.ControllerClock;
import org.pragmatica.temper.v2.temperd.rows.RowRead;
import org.pragmatica.temper.v2.temperd.rows.StateCodec;
import org.pragmatica.temper.v2.temperd.rows.TicketRows;


/// The admin cancel of a ticket in ONE transaction: the row locked `FOR UPDATE`, the core's [Ticket#cancelledByRole] applied after the
/// lazy lapse the Tickets slice's cancel applies (an offer older than `K` or a queue deadline past is read as the lapse it is: the
/// cancel never acts on a lease that has already ended), the state written, and the one `admin_acts` row. A sealed ticket is the
/// core's `TicketAlreadySealed` (`409`); nothing is written then, row included. Who may cancel is the route's check: role `admin`;
/// this admin path bypasses the lane compare of C-S3-CANCEL (as amended: the admin key authenticates the bypass; the lane compare
/// binds every non-admin cancel, `Ticket#cancelledBy`).
/// The controller's start for the lapse is `ControllerClock`'s, the one source the Tickets slice, the poll and the fleet reads share.
sealed interface CancelAct {
    String LOCKED = TicketRows.SELECT_ROWS + " WHERE t.id = ? FOR UPDATE";

    static Promise<Acted> cancel(SqlConnector connector, CancelCommand command) {
        return act(command).async()
                  .flatMap(act -> connector.transactional(transaction -> cancelled(transaction, act)));
    }

    private static Result<AdminAct> act(CancelCommand command) {
        return TicketId.ticketId(command.id())
                       .mapError(failure -> BadRequest.badRequest("ticket",
                                                                  failure.message()))
                       .flatMap(id -> AdminLog.act("cancel",
                                                   id.text(),
                                                   command.key(),
                                                   command.cause()));
    }

    private static Promise<Acted> cancelled(SqlConnector transaction, AdminAct act) {
        return transaction.queryOptional(LOCKED,
                                         RowRead.reading(TicketRows::ticket),
                                         act.target())
                          .flatMap(found -> found.async(NoSuchTicket.noSuchTicket(act.target())))
                          .flatMap(read -> read.decodedOr(UnreadableTicket::unreadableTicket)
                                               .async())
                          .flatMap(row -> ControllerClock.read()
                                                         .async()
                                                         .flatMap(read -> effect(transaction, act, row, read)));
    }

    /// The instant of `read` is the one of the transition, of the lapse and of the `admin_acts` row.
    private static Promise<Acted> effect(SqlConnector transaction, AdminAct act, Ticket row, ReadClock read) {
        return row.lapsedThenCancelledByRole(read)
                  .async()
                  .flatMap(next -> written(transaction, next))
                  .flatMap(state -> logged(transaction,
                                           act,
                                           read.now(),
                                           state));
    }

    private static Promise<String> written(SqlConnector transaction, Ticket next) {
        return TicketRows.stateParameters(next)
                         .async()
                         .flatMap(parameters -> transaction.update(TicketRows.UPDATE_STATE, parameters))
                         .flatMap(_ -> StateCodec.encode(next.state()).async())
                         .map(StateCodec.Columns::state);
    }

    private static Promise<Acted> logged(SqlConnector transaction, AdminAct act, UtcInstant at, String state) {
        return AdminLog.record(transaction, act, at).map(stamped -> Acted.acted(stamped, state));
    }

    record unused() implements CancelAct {}
}
