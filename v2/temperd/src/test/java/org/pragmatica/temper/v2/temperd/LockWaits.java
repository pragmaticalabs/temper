package org.pragmatica.temper.v2.temperd;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;

/// How a lock-overlap proof observes the overlap instead of sleeping for it: the holder ends only after the database shows a backend
/// blocked by THAT holder (`pg_stat_activity.wait_event_type = 'Lock'` and the holder's pid in `pg_blocking_pids`), and a deadline is a
/// failure, never a pass. The scope is the holder's own pid, which is unique to the test's connection: a backend waiting on any
/// other lock (another test's, another holder's) is not the observation. Stamps the code under test takes come from the JVM clock,
/// so the instant this returns is a lower bound for any time the waiter takes after it gets the lock.
public interface LockWaits {
    Duration DEADLINE = Duration.ofSeconds(30);
    long POLL_MILLIS = 20;

    String BLOCKED_BY = "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND ?::int = ANY(pg_blocking_pids(pid))";

    /// The backend pid of `connection`: capture it once the connection holds its locks.
    static int backendOf(Connection connection) throws SQLException {
        try (var handle = connection.createStatement();
             var rows = handle.executeQuery("SELECT pg_backend_pid()")) {
            rows.next();
            return rows.getInt(1);
        }
    }

    /// Blocks until a backend is blocked on a lock the backend `holderPid` holds; returns the instant it was seen.
    static Instant awaitBlockedBy(String jdbcUrl, int holderPid) throws Exception {
        return awaitBlockedBy(jdbcUrl, holderPid, DEADLINE);
    }

    /// As [#awaitBlockedBy(String, int)] with a `deadline` after which this throws `AssertionError`.
    static Instant awaitBlockedBy(String jdbcUrl, int holderPid, Duration deadline) throws Exception {
        var limit = System.nanoTime() + deadline.toNanos();

        try (var connection = DriverManager.getConnection(jdbcUrl);
             var statement = connection.prepareStatement(BLOCKED_BY)) {
            statement.setInt(1, holderPid);
            while (!blocked(statement)) {
                if (System.nanoTime() > limit) {
                    throw new AssertionError("no backend is blocked by backend " + holderPid + " after " + deadline + ": the waiter never queued behind the held lock");
                }
                Thread.sleep(POLL_MILLIS);
            }
        }
        return Instant.now();
    }

    /// Blocks until the JVM clock is past `instant`; a time that must elapse during a wait (an offer that ages out) is observed, not slept for.
    static void awaitClockPast(Instant instant) throws InterruptedException {
        while (!Instant.now().isAfter(instant)) {
            Thread.sleep(POLL_MILLIS);
        }
    }

    private static boolean blocked(PreparedStatement statement) throws SQLException {
        try (var rows = statement.executeQuery()) {
            rows.next();
            return rows.getLong(1) > 0;
        }
    }
}
