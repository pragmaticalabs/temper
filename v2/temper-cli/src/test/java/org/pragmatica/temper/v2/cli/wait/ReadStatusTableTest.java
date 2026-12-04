package org.pragmatica.temper.v2.cli.wait;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Cause;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S5M-WAIT, the ONE status table ("a wait retries only what can heal"): one test per row. A 200 is read; a refused key
/// (401, 403) is terminal, exit 31; a missing route or ticket (404) is terminal, exit 30, and the message names the path; a
/// server error (5xx) heals, counted as unreached, 21. MARKED GUESS: every other status (3xx, other 4xx) is read as unreached
/// too, since the ruling names no other row; the exit codes of the failures not made of a status are pinned beside them.
class ReadStatusTableTest {
    private static ReadFailure rowOf(int status) {
        var result = ReadFailure.ofStatus(status, "/api/v1/tickets/t-1");
        var holder = new Cause[1];

        result.onFailure(cause -> holder[0] = cause);

        assertThat(holder[0]).as("status %d is a failure row", status).isInstanceOf(ReadFailure.class);

        return (ReadFailure) holder[0];
    }

    @Test
    void ok200_isRead() {
        assertThat(ReadFailure.ofStatus(200, "/api/v1/alarms").isSuccess()).isTrue();
    }

    @Test
    void status401_isTerminalAuth31() {
        var row = rowOf(401);

        assertThat(row).isInstanceOf(ReadFailure.Auth.class);
        assertThat(row.heals()).isFalse();
        assertThat(row.code()).isEqualTo(31);
    }

    @Test
    void status403_isTerminalAuth31() {
        var row = rowOf(403);

        assertThat(row).isInstanceOf(ReadFailure.Auth.class);
        assertThat(row.heals()).isFalse();
        assertThat(row.code()).isEqualTo(31);
    }

    @Test
    void status404_isTerminalMissing30_andNamesThePath() {
        var row = rowOf(404);

        assertThat(row).isInstanceOf(ReadFailure.Missing.class);
        assertThat(row.heals()).isFalse();
        assertThat(row.code()).isEqualTo(30);
        assertThat(row.message()).contains("/api/v1/tickets/t-1");
    }

    @Test
    void status500_heals_asUnreach21() {
        assertHeals(rowOf(500));
    }

    @Test
    void status502_heals_asUnreach21() {
        assertHeals(rowOf(502));
    }

    @Test
    void status503_heals_asUnreach21() {
        assertHeals(rowOf(503));
    }

    @Test
    void status504_heals_asUnreach21() {
        assertHeals(rowOf(504));
    }

    @Test
    void otherStatus429_isReadAsUnreach_markedGuess() {
        assertHeals(rowOf(429));
    }

    @Test
    void connectionFailureAndTimeout_heal_asUnreach21() {
        assertHeals(ReadFailure.Unreachable.unreachable(0, "connection refused"));
    }

    @Test
    void unreadableAnswer_isTerminalProtocol32() {
        var row = ReadFailure.Protocol.protocol("test", "verdict BOGUS(x)");

        assertThat(row.heals()).isFalse();
        assertThat(row.code()).isEqualTo(32);
    }

    private static void assertHeals(ReadFailure row) {
        assertThat(row).isInstanceOf(ReadFailure.Unreachable.class);
        assertThat(row.heals()).isTrue();
        assertThat(row.code()).isEqualTo(21);
    }
}
