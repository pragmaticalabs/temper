package org.pragmatica.temper.v2.temperd.admin;

import java.time.Instant;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.controller.ReadClock;
import org.pragmatica.temper.v2.protocol.admin.AdminAct;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.rows.ControllerClock;
import org.pragmatica.temper.v2.temperd.admin.AdminError.BadRequest;


/// The `admin_acts` row of every admin call (design 3.2, A1 L5): `{at, verb, target, key, cause}`, insert-only, written in the
/// transaction of the call's effect, `at` being the effect's own instant (one clock per act: [#now], read after the act's locks). [#act] is the whole of the refusal: a call whose `cause` is none of `ours`, `product`,
/// `service`, or that names no key, fails here, before any transaction opens, so it changes nothing and leaves no row.
/// Columns `acted_at` and `key_name` are V001's names for `at` and `key`.
sealed interface AdminLog {
    String INSERT = "INSERT INTO admin_acts(acted_at, verb, target, key_name, cause) VALUES (?, ?, ?, ?, ?)";

    /// The act of a call made now by the Terra key `key`, or the `400` that refuses the call.
    static Result<AdminAct> act(String verb, String target, String key, String cause) {
        return Result.all(Verify.ensure(key,
                                        Verify.Is::present,
                                        BadRequest.badRequest("key", "the call names no Terra key")),
                          UtcInstant.utcInstant(Instant.now()))
                     .flatMap((named, at) -> AdminAct.adminAct(at, verb, target, named, cause).mapError(failure -> BadRequest.badRequest("cause",
                                                                                                                                         failure.message())));
    }

    /// The one instant of an act, read inside the effect's transaction after the act's locks: the effect's time, and the `at` of the row.
    static Promise<UtcInstant> now() {
        return ControllerClock.read()
                              .map(ReadClock::now)
                              .async();
    }

    /// The row, written on `transaction` beside the effect and stamped with `at`, the instant the effect used (the call's arrival, which
    /// [#act] stamped, is not the time of the act: a lock can delay the effect). The stamped act is what the caller answers with.
    static Promise<AdminAct> record(SqlConnector transaction, AdminAct act, UtcInstant at) {
        return AdminAct.adminAct(at,
                                 act.verb(),
                                 act.target(),
                                 act.key(),
                                 act.cause().text())
                       .async()
                       .flatMap(stamped -> insert(transaction, stamped));
    }

    private static Promise<AdminAct> insert(SqlConnector transaction, AdminAct act) {
        return transaction.update(INSERT,
                                  act.at().value(),
                                  act.verb(),
                                  act.target(),
                                  act.key(),
                                  act.cause().text())
                          .map(_ -> act);
    }

    record unused() implements AdminLog {}
}
