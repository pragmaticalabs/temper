package org.pragmatica.temper.v2.temperd.fleet;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.temperd.Stderr;

import static org.assertj.core.api.Assertions.assertThat;

/// Invariant (CTO C-V228-R1): an alarm name is the agent's free string (`local_alarms[]` of its poll), so what a read of
/// `GET /api/v1/alarms` writes for it is ONE journal line, the control characters visible as escapes. Breaking input: an agent poll whose
/// local alarm carries `\n\r` and a second, forged `temperd alarm open:` line.
class AgentAlarmNameIsOneJournalLineTest extends FleetTestBase {
    @Test
    void aLocalAlarmWithNewlines_isOneEscapedLine() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_B, 5, 1000);
        assertThat(poll(HOST_B, pollWith(1000, List.of("evil\n\rtemperd alarm open: forged"))).statusCode()).isEqualTo(200);

        var lines = Stderr.during(() -> get("/api/v1/alarms", SUBMIT_KEY));

        var alarmLines = lines.stream().filter(line -> line.contains("temperd alarm open:")).toList();

        assertThat(lines).as("stderr: " + lines).hasSize(1);
        assertThat(alarmLines.getFirst()).isEqualTo("temperd alarm open: evil\\n\\rtemperd alarm open: forged(host-b)");
    }
}
