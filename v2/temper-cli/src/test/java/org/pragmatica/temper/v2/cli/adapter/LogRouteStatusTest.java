package org.pragmatica.temper.v2.cli.adapter;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.adapter.FakeController.Reply;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;

import static org.assertj.core.api.Assertions.assertThat;

/// The log route's own status table on the wire client (delta-log-laneclose 1.4): 200 is the body verbatim; 404, 409 and 410 are a refusal that
/// names the controller's reason (exit 30); 500 is the error code (32, MARKED GUESS G2) with the reason, and is NOT the retried UNREACH that
/// every other route reads a 5xx as; a connection failure is UNREACH (21); a refused key is 31.
class LogRouteStatusTest {
    private static final Duration SHORT = Duration.ofMillis(300);

    private static String problem(int status, String detail) {
        return "{\"type\":\"about:blank\",\"title\":\"x\",\"status\":" + status + ",\"detail\":\"" + detail + "\"}";
    }

    private static int codeOf(Result<String> result) {
        return result.fold(cause -> switch (cause) {
            case ReadFailure failure -> failure.code();
            case Refusal refusal -> refusal.code();
            default -> -1;
        }, _ -> 0);
    }

    private static String messageOf(Result<String> result) {
        return result.fold(cause -> cause.message(), body -> body);
    }

    private Result<String> logOver(int status, String body) throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> new Reply(status, body))) {
            return ControllerClient.controllerClient(controller.url(), "k", SHORT).log("t-1");
        }
    }

    @Test
    void ok_isTheBodyVerbatim() throws Exception {
        assertThat(messageOf(logOver(200, "line one\nline two\n"))).isEqualTo("line one\nline two\n");
    }

    @Test
    void notFoundConflictAndGone_areRefusalsNamingTheReason() throws Exception {
        var notFound = logOver(404, problem(404, "no-record(CANCELLED)"));
        var conflict = logOver(409, problem(409, "not-ingested(WAITING)"));
        var gone = logOver(410, problem(410, "log-expired(2026-11-01T00:00:00Z)"));

        assertThat(codeOf(notFound)).isEqualTo(30);
        assertThat(messageOf(notFound)).contains("no-record(CANCELLED)");
        assertThat(codeOf(conflict)).isEqualTo(30);
        assertThat(messageOf(conflict)).contains("not-ingested(WAITING)");
        assertThat(codeOf(gone)).isEqualTo(30);
        assertThat(messageOf(gone)).contains("log-expired(");
    }

    @Test
    void serverError500_isTheErrorCodeWithTheReason_notUnreach() throws Exception {
        var broken = logOver(500, problem(500, "archive-corrupt"));

        assertThat(codeOf(broken)).isEqualTo(32);
        assertThat(messageOf(broken)).contains("archive-corrupt");
    }

    @Test
    void refusedKey_is31_andNoConnection_isUnreach21() throws Exception {
        assertThat(codeOf(logOver(401, ""))).isEqualTo(31);

        var controller = FakeController.serving("/api/v1/tickets/", _ -> new Reply(200, ""));
        var url = controller.url();

        controller.close();
        assertThat(codeOf(ControllerClient.controllerClient(url, "k", SHORT).log("t-1"))).isEqualTo(21);
    }

    @Test
    void theRouteAsked_isTheTicketsLogPath_withTheKey() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> new Reply(200, "x"))) {
            ControllerClient.controllerClient(controller.url(), "k", SHORT).log("t-1");

            assertThat(controller.requests()).containsExactly("/api/v1/tickets/t-1/log|k");
        }
    }
}
