package org.pragmatica.temper.v2.temperd.admin;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.BookingMode;
import org.pragmatica.temper.v2.protocol.admin.AdminAct;
import org.pragmatica.temper.v2.temperd.admin.Admin.Acted;
import org.pragmatica.temper.v2.temperd.admin.Admin.BookingCommand;
import org.pragmatica.temper.v2.temperd.admin.AdminError.BadRequest;
import org.pragmatica.temper.v2.temperd.rows.BookingModes;


/// The booking mode (`temper admin booking <mode>`, #576) in ONE transaction: the `booking_mode` row upserted and the one `admin_acts`
/// row, whose `target` is the mode. A text that is no mode is refused before any write, like a missing cause.
sealed interface BookingAct {
    /// The parsed command: the act to log and the mode to set.
    record Parsed(AdminAct act, BookingMode mode) {
        static Parsed parsed(AdminAct act, BookingMode mode) {
            return new Parsed(act, mode);
        }
    }

    static Promise<Acted> booking(SqlConnector connector, BookingCommand command) {
        return parsed(command).async()
                     .flatMap(parsed -> connector.transactional(transaction -> set(transaction, parsed)));
    }

    private static Result<Parsed> parsed(BookingCommand command) {
        return BookingMode.bookingMode(command.mode())
                          .toResult(BadRequest.badRequest("mode", "not one of off, shadow, on"))
                          .flatMap(mode -> parsed(mode, command));
    }

    private static Result<Parsed> parsed(BookingMode mode, BookingCommand command) {
        return AdminLog.act("booking",
                            mode.text(),
                            command.key(),
                            command.cause())
                       .map(act -> Parsed.parsed(act, mode));
    }

    private static Promise<Acted> set(SqlConnector transaction, Parsed parsed) {
        return AdminLog.now()
                       .flatMap(at -> BookingModes.set(transaction,
                                                       parsed.mode(),
                                                       at)
                                                  .flatMap(_ -> AdminLog.record(transaction,
                                                                                parsed.act(),
                                                                                at)))
                       .map(stamped -> Acted.acted(stamped,
                                                   parsed.mode().text()));
    }

    record unused() implements BookingAct {}
}
