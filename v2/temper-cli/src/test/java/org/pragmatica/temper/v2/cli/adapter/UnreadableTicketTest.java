package org.pragmatica.temper.v2.cli.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.cli.adapter.FakeController.Reply;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

import static org.assertj.core.api.Assertions.assertThat;

/// temper#556: a ticket row the controller cannot decode is served with the state `UNREADABLE` and no spec, record or verdict.
/// `wait` ends on it at once, never as passed, and says so; `show` prints the state.
class UnreadableTicketTest {
    private static final String BODY = "{\"id\":\"t10000000000\",\"state\":\"UNREADABLE\",\"lane\":\"l1\"}";

    @Test
    void wait_endsAtOnceNonZero_andSaysUnreadable(@TempDir Path home, @TempDir Path dir) throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok(BODY))) {
            var environment = ControllerFiles.environment(home, controller.url(), "k");
            var file = dir.resolve("r.json");

            var answer = Main.run(List.of("wait", "ticket:t10000000000", "--deadline", "1", "--result", file.toString()), environment::get);
            var written = Files.readString(file);
            var result = ProtocolJson.mapper().readString(written, WaitResult.class).unwrap();

            assertThat(answer.code()).isEqualTo(15);
            assertThat(answer.out()).contains("ticket:t10000000000 unreadable").doesNotContain("PASSED");
            assertThat(written).contains("ticket:t10000000000 unreadable").doesNotContain("PASSED");
            assertThat(result.outcome()).isEqualTo(WaitOutcome.INCOMPLETE);
        }
    }

    @Test
    void briefPrintsTheState() {
        assertThat(BriefLine.brief(BODY).unwrap()).startsWith("t10000000000 UNREADABLE");
    }
}
