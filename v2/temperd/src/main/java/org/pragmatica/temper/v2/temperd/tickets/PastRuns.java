package org.pragmatica.temper.v2.temperd.tickets;

import java.util.List;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.temper.v2.controller.LearnedBooking;
import org.pragmatica.temper.v2.controller.ShapeKey;
import org.pragmatica.temper.v2.protocol.spec.Spec;


/// The booking a submit learns from the past runs of its shape (#576).
sealed interface PastRuns {
    /// The newest [LearnedBooking#RUNS] runs of a shape that are evidence, by the index of V013.
    String LAST_USES = "SELECT run_use FROM tickets WHERE md5(shape_key) = md5(?) AND shape_key = ? AND run_use IS NOT NULL"
                     + " ORDER BY run_ended_at DESC LIMIT " + LearnedBooking.RUNS;

    /// None for a spec that is refused or whose kind does not learn. FER: a history that cannot be read gives none too, so the
    /// ticket books what was asked and the submit succeeds.
    static Promise<Option<Long>> learned(SqlConnector connector, Option<Spec> spec) {
        return spec.filter(parsed -> LearnedBooking.learns(parsed.kind()))
                   .map(parsed -> fromRuns(connector, parsed))
                   .or(Promise.success(Option.none()));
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
        return LearnedBooking.booking(LearnedBooking.asked(spec), spec.kind(), LearnedBooking.filtered(spec), uses);
    }

    record unused() implements PastRuns {}
}
