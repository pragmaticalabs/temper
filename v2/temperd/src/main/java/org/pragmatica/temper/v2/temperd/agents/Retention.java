package org.pragmatica.temper.v2.temperd.agents;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.temperd.rows.Archives;
import org.pragmatica.temper.v2.temperd.rows.Blobs;


/// Retention (D:1498, row T1 of the Terra gaps): Terra has no schedules, so retention runs at the FIRST POLL after each clock hour, under
/// a guard row. There is no timer and no thread: [#atPoll] is called by the poll. The guard is one statement over `retention_runs`
/// (`INSERT ... ON CONFLICT DO UPDATE ... WHERE hour_start < <this hour>`): the first poll of an hour changes the row and runs retention;
/// a concurrent poll waits on the row lock and then sees the hour taken, so it changes nothing and runs nothing. The guard and the two
/// deletes ([Archives#expire], [Blobs#expire]) are one transaction, so a run that fails leaves the hour untaken and the next poll
/// retries it. MARKED GUESS: both periods are 30 days (the design names none for the controller; the agent's own 7 days, TK5, are its
/// buffer). Settled by the CTO or the owner.
sealed interface Retention {
    Duration PERIOD = Duration.ofDays(30);

    String GUARD = "INSERT INTO retention_runs(id, hour_start, runs) VALUES (1, ?, 1)"
                 + " ON CONFLICT (id) DO UPDATE SET hour_start = EXCLUDED.hour_start, runs = retention_runs.runs + 1"
                 + " WHERE retention_runs.hour_start < EXCLUDED.hour_start";

    /// Runs retention when no poll has yet in this hour. FER (degrade forward): a failure of the run is absorbed, so the poll that
    /// triggered it is still answered; the guard moved with the deletes in one transaction, so the failed run is rolled back whole and
    /// the next poll runs it again. What this earns: retention is late by the polls it failed, never skipped for an hour, and never
    /// able to fail a poll. Pinned by `RetentionAtThePollTest.aFailingRetention_doesNotFailThePoll_andIsRetriedAtTheNext`.
    static Promise<Unit> atPoll(SqlConnector connector) {
        return connector.transactional(tx -> due(tx,
                                                 Instant.now()))
                        .recover(_ -> Unit.unit());
    }

    private static Promise<Unit> due(SqlConnector tx, Instant now) {
        return tx.update(GUARD,
                         now.truncatedTo(ChronoUnit.HOURS))
                 .flatMap(changed -> changed == 0
                                     ? Promise.success(Unit.unit())
                                     : expired(tx,
                                               now.minus(PERIOD)));
    }

    private static Promise<Unit> expired(SqlConnector tx, Instant cutoff) {
        return Archives.expire(tx, cutoff).flatMap(_ -> Blobs.expire(tx, cutoff));
    }

    record unused() implements Retention {}
}
