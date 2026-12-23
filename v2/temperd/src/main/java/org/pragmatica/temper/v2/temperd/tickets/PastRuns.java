package org.pragmatica.temper.v2.temperd.tickets;

import java.util.List;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.temper.v2.controller.BookingMode;
import org.pragmatica.temper.v2.controller.LearnedBooking;
import org.pragmatica.temper.v2.controller.ShapeKey;
import org.pragmatica.temper.v2.controller.Submission;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.temperd.rows.BookingModes;


/// The booking a submit learns from the past runs of its shape (#576).
sealed interface PastRuns {
    /// The newest [LearnedBooking#RUNS] runs of a shape that are evidence, by the index of V013.
    String LAST_USES = "SELECT run_use FROM tickets WHERE md5(shape_key) = md5(?) AND shape_key = ? AND run_use IS NOT NULL"
                     + " ORDER BY run_ended_at DESC LIMIT " + LearnedBooking.RUNS;

    /// What a submit does with the learned value: `stored` is written beside the ticket, and booked when `booked`.
    record Booking(Option<Long> stored, boolean booked) {
        static Booking booking(Option<Long> stored, BookingMode mode) {
            return new Booking(stored, mode == BookingMode.ON);
        }

        Submission applied(Submission submission) {
            return stored.filter(_ -> booked)
                         .map(submission::withBudget)
                         .or(submission);
        }
    }

    /// FER: a mode that cannot be read is [BookingMode#SHADOW], so the ticket books what was asked and the submit succeeds.
    static Promise<Booking> learned(SqlConnector connector, Option<Spec> spec) {
        return BookingModes.read(connector)
                           .recover(_ -> BookingMode.SHADOW)
                           .flatMap(mode -> learned(connector, spec, mode));
    }

    /// Nothing for a spec that is refused or whose kind does not learn, nor with [BookingMode#OFF]. FER: a history that cannot be read
    /// gives nothing too, so the ticket books what was asked and the submit succeeds.
    private static Promise<Booking> learned(SqlConnector connector, Option<Spec> spec, BookingMode mode) {
        return spec.filter(_ -> mode != BookingMode.OFF)
                   .filter(parsed -> LearnedBooking.learns(parsed.kind()))
                   .map(parsed -> fromRuns(connector, parsed))
                   .or(Promise.success(Option.none()))
                   .map(stored -> Booking.booking(stored, mode));
    }

    private static Promise<Option<Long>> fromRuns(SqlConnector connector, Spec spec) {
        var key = ShapeKey.shapeKey(spec).text();

        return connector.queryList(LAST_USES,
                                   row -> row.getLong("run_use"),
                                   key,
                                   key)
                        .map(uses -> Option.some(booking(spec, uses)))
                        .recover(_ -> Option.none());
    }

    private static long booking(Spec spec, List<Long> uses) {
        return LearnedBooking.booking(spec.asked(), spec.kind(), LearnedBooking.filtered(spec), uses);
    }

    record unused() implements PastRuns {}
}
