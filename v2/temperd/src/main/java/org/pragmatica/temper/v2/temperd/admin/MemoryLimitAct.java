package org.pragmatica.temper.v2.temperd.admin;

import java.util.regex.Pattern;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.ControllerError.HostTransitionRefused;
import org.pragmatica.temper.v2.controller.Host;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.HostState;
import org.pragmatica.temper.v2.protocol.admin.AdminAct;
import org.pragmatica.temper.v2.temperd.admin.Admin.Acted;
import org.pragmatica.temper.v2.temperd.admin.Admin.MemoryLimitCommand;
import org.pragmatica.temper.v2.temperd.admin.AdminError.BadRequest;
import org.pragmatica.temper.v2.temperd.admin.AdminError.NoSuchHost;
import org.pragmatica.temper.v2.temperd.rows.HostRows;


/// `POST /api/v1/hosts/{h}/memory-limit?gib=<whole GiB>|off`: a bound of the memory a host counts as its own for jobs. It only
/// lowers what the host works out for itself, so a machine used for other things too keeps memory free for them. An overbooked host books
/// its percent of the lowered figure. Jobs that already run are left alone. Setting is refused for a retired host, and for one that has not
/// reported its memory yet: its first figure is kept as what the host has, and must not be the limit. Off is never refused.
sealed interface MemoryLimitAct {
    String OFF = "off";
    int MAX_GIB = 4096;
    Pattern GIB = Pattern.compile("^[1-9][0-9]{0,3}$");
    String SET = "UPDATE hosts SET memory_limit = ? WHERE name = ?";
    String CLEAR = "UPDATE hosts SET memory_limit = NULL WHERE name = ?";

    record Parsed(AdminAct act, HostName host, Option<Integer> gib) {
        static Parsed parsed(AdminAct act, HostName host, Option<Integer> gib) {
            return new Parsed(act, host, gib);
        }
    }

    static Promise<Acted> memoryLimit(SqlConnector connector, MemoryLimitCommand command) {
        return parsed(command).async()
                     .flatMap(parsed -> connector.transactional(transaction -> performed(transaction, parsed)));
    }

    private static Result<Parsed> parsed(MemoryLimitCommand command) {
        return HostName.hostName(command.host())
                       .mapError(failure -> BadRequest.badRequest("host",
                                                                  failure.message()))
                       .flatMap(host -> gib(command.gib()).flatMap(gib -> parsed(host, gib, command)));
    }

    private static Result<Parsed> parsed(HostName host, Option<Integer> gib, MemoryLimitCommand command) {
        return AdminLog.act("memory-limit",
                            host.text() + " " + text(gib),
                            command.key(),
                            command.cause())
                       .map(act -> Parsed.parsed(act, host, gib));
    }

    private static Result<Option<Integer>> gib(String text) {
        if (OFF.equals(text)) {
            return Result.success(Option.none());
        }

        return GIB.matcher(text).matches() && Integer.parseInt(text) <= MAX_GIB
               ? Result.success(Option.some(Integer.parseInt(text)))
               : BadRequest.badRequest("gib", "off or a whole number from 1 to " + MAX_GIB).result();
    }

    private static Promise<Acted> performed(SqlConnector transaction, Parsed parsed) {
        return transaction.queryOptional(HostAct.LOCKED,
                                         HostRows::stored,
                                         parsed.host().text())
                          .flatMap(found -> found.async(NoSuchHost.noSuchHost(parsed.host().text())))
                          .flatMap(stored -> judged(stored.host(),
                                                    parsed.gib()).async())
                          .flatMap(host -> stated(transaction,
                                                  host,
                                                  parsed.gib()))
                          .flatMap(_ -> logged(transaction, parsed));
    }

    private static Result<Host> judged(Host host, Option<Integer> gib) {
        if (gib.isEmpty()) {
            return Result.success(host);
        }

        if (host.state() == HostState.RETIRED) {
            return HostTransitionRefused.hostTransitionRefused(host.name(),
                                                               "memory-limit")
                                        .result();
        }

        return host.hNominal() == 0
               ? BadRequest.badRequest("host",
                                       host.name().text() + " has not reported its memory yet")
                           .result()
               : Result.success(host);
    }

    private static Promise<Integer> stated(SqlConnector transaction, Host host, Option<Integer> gib) {
        return gib.fold(() -> transaction.update(CLEAR,
                                                 host.name().text()),
                        count -> transaction.update(SET,
                                                    (long) count << 30,
                                                    host.name().text()));
    }

    private static Promise<Acted> logged(SqlConnector transaction, Parsed parsed) {
        return AdminLog.now()
                       .flatMap(at -> AdminLog.record(transaction,
                                                      parsed.act(),
                                                      at))
                       .map(stamped -> Acted.acted(stamped,
                                                   text(parsed.gib())));
    }

    private static String text(Option<Integer> gib) {
        return gib.map(count -> count + " GiB")
                  .or(OFF);
    }

    record unused() implements MemoryLimitAct {}
}
