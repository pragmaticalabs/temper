package org.pragmatica.temper.v2.temperd.rows;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.controller.BookingMode;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// The one row of `booking_mode` (#576), read at every submit, so a flip needs no restart.
public sealed interface BookingModes {
    String READ = "SELECT mode FROM booking_mode";

    String SET = "INSERT INTO booking_mode(id, mode, set_at, off_cause) VALUES (1, ?, ?, NULL) ON CONFLICT (id) DO UPDATE SET"
               + " mode = EXCLUDED.mode, set_at = EXCLUDED.set_at, off_cause = NULL";

    String OFF_CAUSE = "SELECT off_cause FROM booking_mode WHERE off_cause IS NOT NULL";
    String LOCK_ON = "SELECT set_at FROM booking_mode WHERE mode = 'on' FOR UPDATE";

    String JUDGED = "SELECT count(*) AS ended, count(*) FILTER (WHERE run_own_limit) AS killed FROM tickets"
                  + " WHERE run_below_asked AND run_ended_at >= GREATEST(?::timestamptz, (SELECT set_at FROM booking_mode))";

    String SWITCH_OFF = "UPDATE booking_mode SET mode = 'off', off_cause = ? WHERE mode = 'on'";

    /// The runs booked below asked that the switch-off judges.
    record Judged(long ended, long killed) {
        static Judged judged(long ended, long killed) {
            return new Judged(ended, killed);
        }

        String cause() {
            return killed + " of " + ended + " runs booked below asked hit their own limit";
        }
    }

    /// The mode of the next submit; no row reads as [BookingMode#UNSET], a text no mode has is a failure.
    static Promise<BookingMode> read(SqlConnector connector) {
        return connector.queryOptional(READ,
                                       row -> row.getString("mode")
                                                 .flatMap(BookingModes::known))
                        .map(found -> found.or(BookingMode.UNSET));
    }

    static Promise<Unit> set(SqlConnector transaction, BookingMode mode, UtcInstant at) {
        return transaction.update(SET,
                                  mode.text(),
                                  at.value())
                          .mapToUnit();
    }

    /// Why the controller switched the mode off itself, while it stays so.
    static Promise<Option<String>> offCause(SqlConnector connector) {
        return connector.queryOptional(OFF_CAUSE, row -> row.getString("off_cause"));
    }

    /// Switches `on` off when the runs that ended since the UTC day of `now` began, and since the mode was set, were killed by their
    /// own limit too often. Its own transaction, after the ingest's commit: the row lock makes concurrent ingests judge one after the
    /// other, each seeing the runs committed before it. FER: a check that fails is dropped, because a run's record is worth more than
    /// the check of it; the next ingest judges the same runs again, and a submit that cannot read the mode books what was asked.
    static Promise<Unit> judged(SqlConnector connector, Instant now) {
        return connector.transactional(transaction -> judgedWhileOn(transaction, now))
                        .recover(_ -> Unit.unit());
    }

    private static Promise<Unit> judgedWhileOn(SqlConnector transaction, Instant now) {
        return transaction.queryOptional(LOCK_ON,
                                         row -> row.getObject("set_at", OffsetDateTime.class))
                          .flatMap(on -> on.map(_ -> judgedSince(transaction,
                                                                 now.truncatedTo(ChronoUnit.DAYS)))
                                           .or(Promise.success(Unit.unit())));
    }

    private static Promise<Unit> judgedSince(SqlConnector transaction, Instant dayStart) {
        return transaction.queryOne(JUDGED,
                                    row -> Result.all(row.getLong("ended"),
                                                      row.getLong("killed"))
                                                 .map(Judged::judged),
                                    dayStart)
                          .flatMap(judged -> switchedOff(transaction, judged));
    }

    private static Promise<Unit> switchedOff(SqlConnector transaction, Judged judged) {
        return BookingMode.killsTooMany(judged.ended(), judged.killed())
               ? transaction.update(SWITCH_OFF,
                                    judged.cause())
                            .mapToUnit()
               : Promise.success(Unit.unit());
    }

    private static Result<BookingMode> known(String text) {
        return BookingMode.bookingMode(text).toResult(unknown(text));
    }

    private static Cause unknown(String text) {
        return Causes.cause("not a booking mode: " + text);
    }

    record unused() implements BookingModes {}
}
