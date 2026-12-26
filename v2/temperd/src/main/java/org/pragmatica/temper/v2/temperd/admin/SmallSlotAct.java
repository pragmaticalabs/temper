package org.pragmatica.temper.v2.temperd.admin;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.ControllerError.HostTransitionRefused;
import org.pragmatica.temper.v2.controller.Host;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.HostState;
import org.pragmatica.temper.v2.protocol.admin.AdminAct;
import org.pragmatica.temper.v2.temperd.admin.Admin.Acted;
import org.pragmatica.temper.v2.temperd.admin.Admin.SmallSlotCommand;
import org.pragmatica.temper.v2.temperd.admin.AdminError.BadRequest;
import org.pragmatica.temper.v2.temperd.admin.AdminError.NoSuchHost;
import org.pragmatica.temper.v2.temperd.admin.AdminError.SmallSlotBelowFloor;
import org.pragmatica.temper.v2.temperd.rows.HostRows;


/// `POST /api/v1/hosts/{h}/small-slot?set=on|off` (temper#624): the switch of the one extra slot for a small job, audited like every
/// admin act. On is refused for a retired host and for one whose nominal H is below [#FLOOR]; off is never refused.
sealed interface SmallSlotAct {
    long FLOOR = 20L<< 30;
    String ON = "on";
    String OFF = "off";
    String SET = "UPDATE hosts SET small_slot = ? WHERE name = ?";

    record Parsed(AdminAct act, HostName host, boolean on) {
        static Parsed parsed(AdminAct act, HostName host, boolean on) {
            return new Parsed(act, host, on);
        }
    }

    static Promise<Acted> smallSlot(SqlConnector connector, SmallSlotCommand command) {
        return parsed(command).async()
                     .flatMap(parsed -> connector.transactional(transaction -> performed(transaction, parsed)));
    }

    private static Result<Parsed> parsed(SmallSlotCommand command) {
        return HostName.hostName(command.host())
                       .mapError(failure -> BadRequest.badRequest("host",
                                                                  failure.message()))
                       .flatMap(host -> state(command.set()).flatMap(on -> parsed(host, on, command)));
    }

    private static Result<Parsed> parsed(HostName host, boolean on, SmallSlotCommand command) {
        return AdminLog.act("small-slot",
                            host.text() + " " + text(on),
                            command.key(),
                            command.cause())
                       .map(act -> Parsed.parsed(act, host, on));
    }

    private static Result<Boolean> state(String set) {
        return ON.equals(set) || OFF.equals(set)
               ? Result.success(ON.equals(set))
               : BadRequest.badRequest("set", "on or off").result();
    }

    private static Promise<Acted> performed(SqlConnector transaction, Parsed parsed) {
        return transaction.queryOptional(HostAct.LOCKED,
                                         HostRows::stored,
                                         parsed.host().text())
                          .flatMap(found -> found.async(NoSuchHost.noSuchHost(parsed.host().text())))
                          .flatMap(stored -> judged(stored.host(),
                                                    parsed.on()).async())
                          .flatMap(host -> transaction.update(SET,
                                                              parsed.on(),
                                                              host.name().text()))
                          .flatMap(_ -> logged(transaction, parsed));
    }

    private static Result<Host> judged(Host host, boolean on) {
        return on
               ? allowed(host)
               : Result.success(host);
    }

    private static Result<Host> allowed(Host host) {
        if (host.state() == HostState.RETIRED) {
            return HostTransitionRefused.hostTransitionRefused(host.name(),
                                                               "small-slot")
                                        .result();
        }

        return host.hNominal() < FLOOR
               ? SmallSlotBelowFloor.smallSlotBelowFloor(host.name().text(),
                                                         host.hNominal())
                                    .result()
               : Result.success(host);
    }

    private static Promise<Acted> logged(SqlConnector transaction, Parsed parsed) {
        return AdminLog.now()
                       .flatMap(at -> AdminLog.record(transaction,
                                                      parsed.act(),
                                                      at))
                       .map(stamped -> Acted.acted(stamped,
                                                   text(parsed.on())));
    }

    private static String text(boolean on) {
        return on
               ? ON
               : OFF;
    }

    record unused() implements SmallSlotAct {}
}
