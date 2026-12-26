package org.pragmatica.temper.v2.temperd.rows;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.ShapeKey;
import org.pragmatica.temper.v2.controller.SmallForecast;
import org.pragmatica.temper.v2.protocol.record.UsualRun;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// temper#624: how long the newest runs of a job's shape took (`tickets.run_seconds`), and the small slot's verdict on a job from it.
/// Only a run that also left a memory reading (`run_use`) is counted, which is what lets the V013 index `tickets_shape_runs` serve
/// the read.
public sealed interface RunTimes {
    /// The median of the newest at most [SmallForecast#RUNS] run times of one shape; SQL null when there is none.
    String MEDIAN = "SELECT median, median IS NOT NULL AS median_set FROM (SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY run_seconds) AS median"
                  + " FROM (SELECT run_seconds FROM tickets WHERE md5(shape_key) = md5(?) AND shape_key = ? AND run_use IS NOT NULL"
                  + " AND run_seconds IS NOT NULL ORDER BY run_ended_at DESC LIMIT " + SmallForecast.RUNS
                  + ") newest) middle";

    /// temper#625: the median of the same newest runs, where a run that ended at its own deadline counts as that deadline, the
    /// least it would have taken. `at_least` says a middle run of the median is one of those. The small slot does not read this.
    String USUAL = "WITH newest AS (SELECT coalesce(run_seconds, (spec->>'run_deadline_seconds')::bigint) AS seconds,"
                 + " run_seconds IS NULL AS limited FROM tickets WHERE md5(shape_key) = md5(?) AND shape_key = ? AND run_use IS NOT NULL"
                 + " AND (run_seconds IS NOT NULL OR (state_detail->>'verdict' = ? AND spec->>'run_deadline_seconds' IS NOT NULL))"
                 + " ORDER BY run_ended_at DESC LIMIT " + SmallForecast.RUNS
                 + "),"
                 + " ranked AS (SELECT seconds, limited, row_number() OVER (ORDER BY seconds, limited) AS place,"
                 + " count(*) OVER () AS total FROM newest)"
                 + " SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY seconds) AS median, count(*) > 0 AS median_set,"
                 + " coalesce(bool_or(limited) FILTER (WHERE place IN ((total + 1) / 2, total / 2 + 1)), false) AS at_least"
                 + " FROM ranked";

    /// What was read: `readable` is false when there was nothing to read it for or the read failed, and then no job is small.
    record History(boolean readable, Option<Double> median) {
        public static final History UNREADABLE = new History(false, Option.none());

        public static History history(Option<Double> median) {
            return new History(true, median);
        }

        public boolean small(Spec spec, long budget) {
            return readable && SmallForecast.small(spec, budget, median);
        }
    }

    /// FER (temper#624): a history that cannot be read costs the job the slot, never the submit; it then waits for ordinary room.
    static Promise<History> history(SqlConnector connector, Option<Spec> spec) {
        return spec.map(parsed -> read(connector, parsed))
                   .or(Promise.success(History.UNREADABLE))
                   .recover(_ -> History.UNREADABLE);
    }

    private static Promise<History> read(SqlConnector connector, Spec spec) {
        var key = ShapeKey.shapeKey(spec).text();

        return connector.queryOne(MEDIAN, RunTimes::median, key, key)
                        .map(History::history);
    }

    private static Result<Option<Double>> median(RowAccessor row) {
        return Parsing.nullable(row, "median", Double.class);
    }

    /// The hint of a submit (temper#625), none without a deadline, a stored run or a median close to the deadline.
    /// FER: a history that cannot be read costs the submit its hint, never the submit.
    static Promise<Option<UsualRun>> usual(SqlConnector connector, Option<Spec> spec) {
        return spec.flatMap(parsed -> parsed.runDeadlineSeconds()
                                            .map(deadline -> usual(connector, parsed, deadline)))
                   .or(Promise.success(Option.none()))
                   .recover(_ -> Option.none());
    }

    private static Promise<Option<UsualRun>> usual(SqlConnector connector, Spec spec, long deadline) {
        var key = ShapeKey.shapeKey(spec).text();
        var timedOut = Verdict.Failed.failed(FailureKind.TIMEOUT).text();

        return connector.queryOne(USUAL, row -> hint(row, deadline), key, key, timedOut);
    }

    private static Result<Option<UsualRun>> hint(RowAccessor row, long deadline) {
        return Result.all(median(row),
                          row.getBoolean("at_least"))
                     .map((median, atLeast) -> median.flatMap(seconds -> UsualRun.nearDeadline(seconds,
                                                                                               deadline,
                                                                                               atLeast)));
    }

    record unused() implements RunTimes {}
}
