package org.pragmatica.temper.v2.temperd.tickets;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.BookingMode;
import org.pragmatica.temper.v2.controller.LearnedBooking;
import org.pragmatica.temper.v2.controller.LearnedBooking.Past;
import org.pragmatica.temper.v2.controller.ShapeKey;
import org.pragmatica.temper.v2.controller.Submission;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.temperd.rows.BookingModes;


/// The booking a submit learns from the past runs of its shape (#576).
sealed interface PastRuns {
    /// The highest use of the newest [LearnedBooking#RUNS] completed runs of a shape, and of the incomplete ones since the oldest of those (all of them
    /// while there are fewer completed runs): an incomplete run takes no place, so it pushes nothing out. 0 is none; no stored use is 0.
    String HIGHEST_USES = "WITH runs AS (SELECT run_use, run_complete, run_ended_at FROM tickets"
                        + " WHERE md5(shape_key) = md5(?) AND shape_key = ? AND run_use IS NOT NULL),"
                        + " oldest AS (SELECT run_ended_at FROM runs WHERE run_complete ORDER BY run_ended_at DESC OFFSET " + (LearnedBooking.RUNS - 1)
                        + " LIMIT 1) SELECT coalesce(max(run_use) FILTER (WHERE run_complete), 0) AS completed,"
                        + " coalesce(max(run_use) FILTER (WHERE NOT run_complete), 0) AS incomplete FROM runs"
                        + " WHERE run_ended_at >= coalesce((SELECT run_ended_at FROM oldest), '-infinity'::timestamptz)";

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

        return connector.queryOne(HIGHEST_USES,
                                  row -> Result.all(row.getLong("completed"),
                                                    row.getLong("incomplete"))
                                               .map(PastRuns::past),
                                  key,
                                  key)
                        .map(past -> Option.some(booking(spec, past)))
                        .recover(_ -> Option.none());
    }

    private static Past past(long completed, long incomplete) {
        return Past.past(use(completed), use(incomplete));
    }

    private static Option<Long> use(long highest) {
        return Option.some(highest).filter(bytes -> bytes > 0);
    }

    private static long booking(Spec spec, Past past) {
        return LearnedBooking.booking(spec.asked(), spec.kind(), LearnedBooking.filtered(spec), past);
    }

    record unused() implements PastRuns {}
}
