package org.pragmatica.temper.v2.temperd.admin;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.controller.ControllerError.HostTransitionRefused;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.HostState;
import org.pragmatica.temper.v2.protocol.admin.AdminAct;
import org.pragmatica.temper.v2.temperd.admin.Admin.Acted;
import org.pragmatica.temper.v2.temperd.admin.Admin.HostCommand;
import org.pragmatica.temper.v2.temperd.admin.AdminError.BadRequest;
import org.pragmatica.temper.v2.temperd.rows.HostCredential;
import org.pragmatica.temper.v2.temperd.rows.HostKeys;
import org.pragmatica.temper.v2.temperd.rows.HostRows;
import org.pragmatica.temper.v2.temperd.rows.HostRows.Stored;


/// `POST /api/v1/hosts/{h}/enrol-code`: a one-time code with which a machine becomes the builder `h`. The outcome of the answer is the
/// code, the only time it is shown; its hash is stored and the `admin_acts` row does not hold it. Allowed for a name with no `hosts` row and for a
/// `NEW` host (after a readmit); any other host is `409`, because the code replaces the host's key and would cut off a working builder.
sealed interface EnrolCodeAct {
    String VERB = "enrol-code";

    record Parsed(HostName host, AdminAct act) {
        static Parsed parsed(HostName host, AdminAct act) {
            return new Parsed(host, act);
        }
    }

    static Promise<Acted> enrolCode(SqlConnector connector, HostCommand command) {
        return parsed(command).async()
                     .flatMap(parsed -> connector.transactional(transaction -> performed(transaction, parsed)));
    }

    private static Result<Parsed> parsed(HostCommand command) {
        return HostName.hostName(command.host())
                       .mapError(failure -> BadRequest.badRequest("host",
                                                                  failure.message()))
                       .flatMap(host -> AdminLog.act(VERB,
                                                     host.text(),
                                                     command.key(),
                                                     command.cause())
                                                .map(act -> Parsed.parsed(host, act)));
    }

    private static Promise<Acted> performed(SqlConnector transaction, Parsed parsed) {
        return transaction.queryOptional(HostAct.LOCKED,
                                         HostRows::stored,
                                         parsed.host().text())
                          .flatMap(found -> enrollable(parsed.host(),
                                                       found).async())
                          .flatMap(_ -> issued(transaction, parsed));
    }

    private static Result<Unit> enrollable(HostName host, Option<Stored> found) {
        return found.filter(stored -> stored.host().state() != HostState.NEW)
                    .fold(Result::unitResult,
                          _ -> HostTransitionRefused.hostTransitionRefused(host, VERB).result());
    }

    private static Promise<Acted> issued(SqlConnector transaction, Parsed parsed) {
        var code = HostCredential.minted(parsed.host());

        return HostCredential.hostCredential(code)
                             .async()
                             .flatMap(credential -> HostKeys.issue(transaction, credential))
                             .flatMap(_ -> AdminLog.now())
                             .flatMap(at -> AdminLog.record(transaction,
                                                            parsed.act(),
                                                            at))
                             .map(stamped -> Acted.acted(stamped, code));
    }

    record unused() implements EnrolCodeAct {}
}
