package org.pragmatica.temper.v2.cli.wait;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Cause;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S5M-WAIT, the ONE status table ("a wait retries only what can heal"): one test per row. A 200 is read; a refused key
/// (401, 403) is terminal, exit 31; a missing route or ticket (404) is terminal, exit 30, and the message names the path; a
/// request timeout (408), a rate limit (429) and a server error (5xx) heal, counted as unreached, 21. The table is CLOSED
/// (C-S5M-WP4): every other status, the 3xx and the remaining 4xx included, is terminal, 32, and the message names the status.
/// The exit codes of the failures not made of a status are pinned beside them. F5/F6 (report v214): the edges of the closed rows
/// are pinned too, one test each: 600 (one above the 5xx upper bound), a 1xx, a 201 and a 407 are each 32, never healed.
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
    void status429_heals_asUnreach21() {
        assertHeals(rowOf(429));
    }

    @Test
    void status408_heals_asUnreach21() {
        assertHeals(rowOf(408));
    }

    @Test
    void status599_theLastOfTheServerErrors_heals() {
        assertHeals(rowOf(599));
    }

    @Test
    void status302_isTerminalProtocol32_andNamesTheStatus() {
        assertClosed(rowOf(302), "302");
    }

    @Test
    void status418_isTerminalProtocol32_andNamesTheStatus() {
        assertClosed(rowOf(418), "418");
    }

    @Test
    void status400_isTerminalProtocol32() {
        assertClosed(rowOf(400), "400");
    }

    @Test
    void status499_theLastOfTheClientErrors_isTerminal() {
        assertClosed(rowOf(499), "499");
    }

    @Test
    void status204_aSuccessThatIsNot200_isTerminal() {
        assertClosed(rowOf(204), "204");
    }

    @Test
    void status600_oneAboveTheServerErrors_isTerminalProtocol32() {
        assertClosed(rowOf(600), "600");
    }

    @Test
    void status100_aInformationalStatus_isTerminalProtocol32() {
        assertClosed(rowOf(100), "100");
    }

    @Test
    void status101_aInformationalStatus_isTerminalProtocol32() {
        assertClosed(rowOf(101), "101");
    }

    @Test
    void status201_aSuccessThatIsNot200_isTerminalProtocol32() {
        assertClosed(rowOf(201), "201");
    }

    @Test
    void status407_proxyAuthRequired_isTerminalProtocol32_notAuth31() {
        assertClosed(rowOf(407), "407");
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

    private static void assertClosed(ReadFailure row, String status) {
        assertThat(row).isInstanceOf(ReadFailure.Protocol.class);
        assertThat(row.heals()).isFalse();
        assertThat(row.code()).isEqualTo(32);
        assertThat(row.message()).contains(status);
    }

    private static void assertHeals(ReadFailure row) {
        assertThat(row).isInstanceOf(ReadFailure.Unreachable.class);
        assertThat(row.heals()).isTrue();
        assertThat(row.code()).isEqualTo(21);
    }
}
