package org.pragmatica.temper.v2.temperd;

import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// [LockWaits] observes the waiter of THE holder it is given. Breaking input: a backend waits on a lock held by connection A while
/// connection B holds a lock nobody waits for; asking about B must run out its deadline and fail (a version that sees "any backend
/// waiting on any lock" returns at once and passes the wrong proof), asking about A sees the waiter.
@Testcontainers
class LockWaitsScopeTest {
    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Test
    void awaitBlockedBy_aWaiterOfAnotherHolder_isNotTheObservationAndTheDeadlineFails() throws Exception {
        var url = POSTGRES.getJdbcUrl() + "&user=" + POSTGRES.getUsername() + "&password=" + POSTGRES.getPassword();

        try (var setup = DriverManager.getConnection(url);
             var holderA = DriverManager.getConnection(url);
             var holderB = DriverManager.getConnection(url);
             var waiter = DriverManager.getConnection(url)) {
            try (var handle = setup.createStatement()) {
                handle.execute("CREATE TABLE a(id int PRIMARY KEY); CREATE TABLE b(id int PRIMARY KEY); INSERT INTO a VALUES (1); INSERT INTO b VALUES (1)");
            }
            lock(holderA, "a");
            lock(holderB, "b");
            var pidA = LockWaits.backendOf(holderA);
            var pidB = LockWaits.backendOf(holderB);
            var pending = CompletableFuture.runAsync(() -> update(waiter, "a"));

            assertThat(LockWaits.awaitBlockedBy(url, pidA)).as("the waiter of A is seen when A is asked about").isNotNull();
            assertThatThrownBy(() -> LockWaits.awaitBlockedBy(url, pidB, Duration.ofSeconds(2)))
                    .isInstanceOf(AssertionError.class)
                    .hasMessageContaining("backend " + pidB);
            holderA.commit();
            pending.get();
        }
    }

    private static void lock(Connection connection, String table) throws Exception {
        connection.setAutoCommit(false);
        try (var handle = connection.createStatement()) {
            handle.execute("SELECT id FROM " + table + " FOR UPDATE");
        }
    }

    private static void update(Connection connection, String table) {
        try (var handle = connection.createStatement()) {
            handle.execute("UPDATE " + table + " SET id = id");
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }
}
