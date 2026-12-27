package org.pragmatica.temper.v2.temperd.admin;

import java.util.List;
import java.util.stream.Collectors;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.Host;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.protocol.admin.AdminAct;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.admin.Admin.Acted;
import org.pragmatica.temper.v2.temperd.admin.Admin.HostCommand;
import org.pragmatica.temper.v2.temperd.admin.AdminError.BadRequest;
import org.pragmatica.temper.v2.temperd.admin.AdminError.NoSuchHost;
import org.pragmatica.temper.v2.temperd.admin.AdminError.UnreadableTicket;
import org.pragmatica.temper.v2.temperd.rows.HostKeys;
import org.pragmatica.temper.v2.temperd.rows.HostRows;
import org.pragmatica.temper.v2.temperd.rows.RowRead;
import org.pragmatica.temper.v2.temperd.rows.TicketRows;
import org.pragmatica.temper.v2.temperd.rows.UnreadableRow;


/// The four host verbs (design 3.2) in ONE transaction each: the `hosts` row locked `FOR UPDATE` (before any `tickets` row, the lock
/// order every writer keeps), the core's transition applied to it, `state` written (`drain`, `retired` and the readmit are the admin's
/// fields; the epoch stays, so a readmit's next poll issues the next number), what the verb does beside the row, and the one
/// `admin_acts` row. `retire` also seals the host's `RUNNING` tickets `LOST(host-retired)` ([Ticket#retiredFrom]) in that
/// transaction; its `OFFERED` tickets are left to `K` (IB3), the retired epoch's accept never reaches the CAS. The seal time is taken
/// after the `tickets` rows are locked, not when the call arrived, and it is the `at` of the `admin_acts` row (one clock per act).
sealed interface HostAct {
    String LOCKED = HostRows.SELECT + " WHERE name = ? FOR UPDATE";
    /// The stored idle time was counted in the state the act ends (`Host.withState`).
    String UPDATE_STATE = "UPDATE hosts SET state = ?, report = report - 'idle_since' WHERE name = ?";

    String RUNNING_ON = TicketRows.SELECT_ROWS
                      + " WHERE state = 'RUNNING' AND state_detail->>'host' = ? ORDER BY id FOR UPDATE";

    /// The host after the verb and the instant of the act.
    record Done(Host next, UtcInstant at) {
        static Done done(Host next, UtcInstant at) {
            return new Done(next, at);
        }
    }

    /// What a verb does on the transaction beside the host row; it answers the instant of the act, read after the verb's locks.
    interface Beside {
        Promise<UtcInstant> on(SqlConnector transaction, Host next);
    }

    static Promise<Acted> drain(SqlConnector connector, HostCommand command) {
        return perform(connector, "drain", command, Host::drained, HostAct::nothing);
    }

    static Promise<Acted> undrain(SqlConnector connector, HostCommand command) {
        return perform(connector, "undrain", command, Host::undrained, HostAct::nothing);
    }

    static Promise<Acted> retire(SqlConnector connector, HostCommand command) {
        return perform(connector, "retire", command, Host::retired, HostAct::sealRunning);
    }

    static Promise<Acted> readmit(SqlConnector connector, HostCommand command) {
        return perform(connector, "readmit", command, Host::readmitted, HostAct::keyForgotten);
    }

    private static Promise<Acted> perform(SqlConnector connector,
                                          String verb,
                                          HostCommand command,
                                          Fn1<Result<Host>, Host> transition,
                                          Beside beside) {
        return act(verb, command).async()
                  .flatMap(act -> connector.transactional(transaction -> performed(transaction, act, transition, beside)));
    }

    private static Result<AdminAct> act(String verb, HostCommand command) {
        return HostName.hostName(command.host())
                       .mapError(failure -> BadRequest.badRequest("host",
                                                                  failure.message()))
                       .flatMap(name -> AdminLog.act(verb,
                                                     name.text(),
                                                     command.key(),
                                                     command.cause()));
    }

    private static Promise<Acted> performed(SqlConnector transaction,
                                            AdminAct act,
                                            Fn1<Result<Host>, Host> transition,
                                            Beside beside) {
        return transaction.queryOptional(LOCKED,
                                         HostRows::stored,
                                         act.target())
                          .flatMap(found -> found.async(NoSuchHost.noSuchHost(act.target())))
                          .flatMap(stored -> transition.apply(stored.host())
                                                       .async())
                          .flatMap(next -> written(transaction, next, beside))
                          .flatMap(done -> logged(transaction, act, done));
    }

    private static Promise<Done> written(SqlConnector transaction, Host next, Beside beside) {
        return transaction.update(UPDATE_STATE,
                                  next.state().name(),
                                  next.name().text())
                          .flatMap(_ -> beside.on(transaction, next))
                          .map(at -> Done.done(next, at));
    }

    private static Promise<Acted> logged(SqlConnector transaction, AdminAct act, Done done) {
        return AdminLog.record(transaction,
                               act,
                               done.at())
                       .map(stamped -> Acted.acted(stamped,
                                                   done.next().state().name()));
    }

    private static Promise<UtcInstant> nothing(SqlConnector transaction, Host next) {
        return AdminLog.now();
    }

    /// The machine that was retired does not come back on its old key: a readmitted host enrols again.
    private static Promise<UtcInstant> keyForgotten(SqlConnector transaction, Host next) {
        return HostKeys.forget(transaction,
                               next.name())
                       .flatMap(_ -> AdminLog.now());
    }

    private static Promise<UtcInstant> sealRunning(SqlConnector transaction, Host next) {
        return transaction.queryList(RUNNING_ON,
                                     RowRead.reading(TicketRows::ticket),
                                     next.name().text())
                          .flatMap(reads -> allReadable(reads).async())
                          .flatMap(rows -> sealed(transaction,
                                                  rows,
                                                  next.name()));
    }

    /// A retire seals every `RUNNING` row of the host; one this release cannot decode is never sealed (#556), so the retire is refused by name
    /// and the transaction rolls back.
    private static Result<List<Ticket>> allReadable(List<RowRead<Ticket>> reads) {
        var bad = reads.stream()
                       .flatMap(RowRead::unreadableOnly)
                       .map(UnreadableRow::id)
                       .collect(Collectors.joining(", "));

        return bad.isEmpty()
               ? Result.success(reads.stream().flatMap(RowRead::decodedOnly).toList())
               : UnreadableTicket.unreadableTicket(bad).result();
    }

    private static Promise<UtcInstant> sealed(SqlConnector transaction, List<Ticket> rows, HostName host) {
        return AdminLog.now().flatMap(at -> sealedAt(transaction, rows, host, at));
    }

    private static Promise<UtcInstant> sealedAt(SqlConnector transaction,
                                                List<Ticket> rows,
                                                HostName host,
                                                UtcInstant at) {
        return Result.allOf(rows.stream().map(row -> TicketRows.stateParameters(row.retiredFrom(host, at))).toList())
                     .async()
                     .flatMap(parameters -> transaction.batch(TicketRows.UPDATE_STATE, parameters))
                     .map(_ -> at);
    }

    record unused() implements HostAct {}
}
