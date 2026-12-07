package org.pragmatica.temper.v2.temperd.fleet;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.temperd.Stderr;

import static org.assertj.core.api.Assertions.assertThat;

/// Invariant (CTO C-V210-ACCEPT, the pre-rehearsal log gate): every alarm temperd raises writes one stderr line naming the alarm and its
/// host or ticket. Alarms are computed on each read of `GET /api/v1/alarms` (§9), so that read is where one is raised. Breaking input: a
/// live host silent past `T`, whose `host-stale(host-a)` is served and, without the gate, written nowhere.
class AlarmReachesTheJournalTest extends FleetTestBase {
    @Test
    void anOpenAlarm_writesALine_namingTheAlarmAndTheHost() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, 120, 1000);

        var lines = Stderr.during(() -> get("/api/v1/alarms", SUBMIT_KEY));

        assertThat(lines.stream().filter(line -> line.contains("temperd alarm open: host-stale(host-a)")).toList()).as("stderr: " + lines)
                                                                                                                  .hasSize(1);
    }

    @Test
    void noOpenAlarm_writesNoAlarmLine() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, 5, 1000);

        var lines = Stderr.during(() -> get("/api/v1/alarms", SUBMIT_KEY));

        assertThat(lines).as("control: a healthy fleet raises nothing").noneMatch(line -> line.contains("temperd alarm"));
    }
}
