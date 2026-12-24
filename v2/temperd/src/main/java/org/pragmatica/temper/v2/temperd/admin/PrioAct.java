package org.pragmatica.temper.v2.temperd.admin;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.parse.Number;
import org.pragmatica.temper.v2.protocol.admin.AdminAct;
import org.pragmatica.temper.v2.temperd.admin.Admin.Acted;
import org.pragmatica.temper.v2.temperd.admin.Admin.PrioCommand;
import org.pragmatica.temper.v2.temperd.admin.AdminError.BadRequest;


/// The priority class of a lane (`temper lane prio L N`, design 11.1) in ONE transaction: the `lane_prio` row upserted, the lane's
/// open tickets raised to it and the one `admin_acts` row. A priority that is no integer is refused before any write, like a missing
/// cause. MARKED GUESS: the log's `target` is the lane only (the row has no field for the value), so the value written is in the answer
/// and in `lane_prio`, not in the log.
///
/// #418: the queue is ordered by the priority stamped on a ticket at its submit, so a raise that wrote only `lane_prio` left the lane's
/// waiting tickets where they were. MARKED GUESS: a lower class reaches only later submits, so a lane can be put back once its tickets
/// are in without sending them to the end of the queue.
sealed interface PrioAct {
    String UPSERT = "INSERT INTO lane_prio(lane, priority) VALUES (?, ?) ON CONFLICT (lane) DO UPDATE SET priority = EXCLUDED.priority";

    /// The tickets of the lane and of the jobs it asked for (`parent`), as a submit reads the class. An `OFFERED` one can lapse back to
    /// `WAITING`. The rows are locked in id order, the order a poll keeps.
    String RAISE = "UPDATE tickets SET priority = ? WHERE id IN (SELECT id FROM tickets WHERE state IN ('WAITING', 'OFFERED')"
                 + " AND coalesce(parent, lane) = ? AND priority < ? ORDER BY id FOR UPDATE)";

    /// The parsed command: the act to log and the class to write.
    record Parsed(AdminAct act, int priority) {
        static Parsed parsed(AdminAct act, int priority) {
            return new Parsed(act, priority);
        }
    }

    static Promise<Acted> prio(SqlConnector connector, PrioCommand command) {
        return parsed(command).async()
                     .flatMap(parsed -> connector.transactional(transaction -> set(transaction, parsed)));
    }

    private static Result<Parsed> parsed(PrioCommand command) {
        return Result.all(Verify.ensure(command.lane(),
                                        Verify.Is::present,
                                        BadRequest.badRequest("lane", "empty")),
                          Number.parseInt(command.priority()).mapError(failure -> BadRequest.badRequest("priority",
                                                                                                        failure.message())))
                     .flatMap((lane, priority) -> parsed(lane, priority, command));
    }

    private static Result<Parsed> parsed(String lane, int priority, PrioCommand command) {
        return AdminLog.act("prio",
                            lane,
                            command.key(),
                            command.cause())
                       .map(act -> Parsed.parsed(act, priority));
    }

    private static Promise<Acted> set(SqlConnector transaction, Parsed parsed) {
        return transaction.update(UPSERT,
                                  parsed.act().target(),
                                  parsed.priority())
                          .flatMap(_ -> transaction.update(RAISE,
                                                           parsed.priority(),
                                                           parsed.act().target(),
                                                           parsed.priority()))
                          .flatMap(_ -> AdminLog.now())
                          .flatMap(at -> AdminLog.record(transaction,
                                                         parsed.act(),
                                                         at))
                          .map(stamped -> Acted.acted(stamped,
                                                      String.valueOf(parsed.priority())));
    }

    record unused() implements PrioAct {}
}
