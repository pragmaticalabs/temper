package org.pragmatica.temper.v2.temperd.admin;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.parse.Number;
import org.pragmatica.temper.v2.controller.ControllerError.HostTransitionRefused;
import org.pragmatica.temper.v2.controller.Host;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.HostState;
import org.pragmatica.temper.v2.controller.Overbook;
import org.pragmatica.temper.v2.protocol.admin.AdminAct;
import org.pragmatica.temper.v2.temperd.admin.Admin.Acted;
import org.pragmatica.temper.v2.temperd.admin.Admin.OverbookCommand;
import org.pragmatica.temper.v2.temperd.admin.AdminError.BadRequest;
import org.pragmatica.temper.v2.temperd.admin.AdminError.NoSuchHost;
import org.pragmatica.temper.v2.temperd.rows.HostRows;


/// `temper admin overbook <host> <percent> <jobs>` and `... <host> off` (O-1224) in ONE transaction: the `hosts` row locked `FOR UPDATE` (the lock a poll
/// takes, so an answer states the pair from before or after the act, never half of it), the pair written, and the one `admin_acts` row, whose
/// `target` holds the values. A missing percent or jobs is refused before any write and never read as `off`. `off` is the way out, so it works for
/// every known host, also a retired one or one below the floor.
sealed interface OverbookAct {
    String OFF = "off";
    String SET = "UPDATE hosts SET overbook_percent = ?, overbook_jobs = ? WHERE name = ?";
    String CLEAR = "UPDATE hosts SET overbook_percent = NULL, overbook_jobs = NULL WHERE name = ?";

    /// The parsed command: the act to log, the host, and the pair to set, or none for `off`.
    record Parsed(AdminAct act, HostName host, Option<Overbook> pair) {
        static Parsed parsed(AdminAct act, HostName host, Option<Overbook> pair) {
            return new Parsed(act, host, pair);
        }
    }

    static Promise<Acted> overbook(SqlConnector connector, OverbookCommand command) {
        return parsed(command).async()
                     .flatMap(parsed -> connector.transactional(transaction -> performed(transaction, parsed)));
    }

    private static Result<Parsed> parsed(OverbookCommand command) {
        return HostName.hostName(command.host())
                       .mapError(failure -> BadRequest.badRequest("host",
                                                                  failure.message()))
                       .flatMap(host -> pair(command).flatMap(pair -> parsed(host, pair, command)));
    }

    private static Result<Parsed> parsed(HostName host, Option<Overbook> pair, OverbookCommand command) {
        return AdminLog.act("overbook",
                            host.text() + " " + text(pair),
                            command.key(),
                            command.cause())
                       .map(act -> Parsed.parsed(act, host, pair));
    }

    private static Result<Option<Overbook>> pair(OverbookCommand command) {
        return OFF.equals(command.percent())
               ? off(command.jobs())
               : number("percent",
                        command.percent()).flatMap(percent -> pair(percent,
                                                                   command.jobs()))
                       .map(Option::some);
    }

    private static Result<Overbook> pair(long percent, String jobs) {
        return number("jobs", jobs).flatMap(count -> Overbook.overbook(percent, count));
    }

    private static Result<Option<Overbook>> off(String jobs) {
        return jobs.isEmpty()
               ? Result.success(Option.none())
               : BadRequest.badRequest("jobs", "off takes no job limit").result();
    }

    private static Result<Long> number(String field, String text) {
        return Number.parseLong(text).mapError(_ -> BadRequest.badRequest(field, "missing or not a whole number"));
    }

    private static Promise<Acted> performed(SqlConnector transaction, Parsed parsed) {
        return transaction.queryOptional(HostAct.LOCKED,
                                         HostRows::stored,
                                         parsed.host().text())
                          .flatMap(found -> found.async(NoSuchHost.noSuchHost(parsed.host().text())))
                          .flatMap(stored -> judged(stored.host(),
                                                    parsed.pair()).async())
                          .flatMap(next -> written(transaction, next))
                          .flatMap(_ -> logged(transaction, parsed));
    }

    private static Result<Host> judged(Host host, Option<Overbook> pair) {
        return pair.fold(() -> Result.success(host.withOverbook(Option.none())),
                         wanted -> overbooked(host, wanted));
    }

    private static Result<Host> overbooked(Host host, Overbook pair) {
        return host.state() == HostState.RETIRED
               ? HostTransitionRefused.hostTransitionRefused(host.name(),
                                                             "overbook")
                                      .result()
               : host.overbooked(pair);
    }

    private static Promise<Integer> written(SqlConnector transaction, Host next) {
        return next.overbook()
                   .fold(() -> transaction.update(CLEAR,
                                                  next.name().text()),
                         pair -> transaction.update(SET,
                                                    pair.percent(),
                                                    pair.jobs(),
                                                    next.name().text()));
    }

    private static Promise<Acted> logged(SqlConnector transaction, Parsed parsed) {
        return AdminLog.now()
                       .flatMap(at -> AdminLog.record(transaction,
                                                      parsed.act(),
                                                      at))
                       .map(stamped -> Acted.acted(stamped,
                                                   text(parsed.pair())));
    }

    private static String text(Option<Overbook> pair) {
        return pair.map(set -> set.percent() + " " + set.jobs())
                   .or(OFF);
    }

    record unused() implements OverbookAct {}
}
