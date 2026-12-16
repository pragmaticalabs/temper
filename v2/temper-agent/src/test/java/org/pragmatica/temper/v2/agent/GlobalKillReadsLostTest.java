package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.window.Window;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import static org.assertj.core.api.Assertions.assertThat;

/// S137: a global kill reads `LOST(host-oom)`. Over fake files: the baseline is read at grant, the host's counters move, the
/// end is read at seal; the window is the table's, the reason is the one S1's `WindowKills.lostReason()` names.
class GlobalKillReadsLostTest {
    private static final Exit FAILED = Exit.Exited.exited(1);
    private static final List<String> OWN = List.of("temper.slice/temper-job-7.service");

    private static WindowFixture host(Path root) {
        return WindowFixture.under(root).vmstat(10).root("user.slice", 4, 0).root("temper.slice", 1, 1).queueLocal(0)
                            .dockerQuiet().own(OWN.getFirst(), 0, 0);
    }

    /// I-W2 (C-364): the global counter is no comparison counter (it counts the job units' kills too), so a kill that no counted cgroup shows reads `host-oom` through the journal's global line, and does not by the
    /// counter alone.
    @Test
    void aGlobalKillLineReadsHostOomAndTheGlobalCounterAloneDoesNot(@TempDir Path root) {
        var fixture = host(root).journal("Out of memory: Killed process 4242 (java) total-vm:1kB\n");
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(11);
        var window = fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).unwrap();

        assertThat(window.kills()).isEqualTo(WindowKills.HOST_OOM);
        assertThat(window.kills().lostReason().unwrap()).isEqualTo(LostReason.HOST_OOM);
        assertThat(window.deltas().vmstatOomKill()).isEqualTo(1);
        assertThat(closedQuiet(root).kills()).isEqualTo(WindowKills.OTHER);
    }

    private static Window closedQuiet(Path root) {
        var fixture = host(root.resolve("quiet"));
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(11);
        return fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).unwrap();
    }

    @Test
    void aKillInsideARootChildWithNoLimitEventReadsHostOomWithTheDeltasRecorded(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(13).root("user.slice", 6, 0);
        var window = fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).unwrap();

        assertThat(window.kills()).isEqualTo(WindowKills.HOST_OOM);
        assertThat(window.deltas().rootChildren()).anySatisfy(child -> {
            assertThat(child.name()).isEqualTo("user.slice");
            assertThat(child.oomKill()).isEqualTo(2);
            assertThat(child.oom()).isEqualTo(0);
        });
    }

    @Test
    void aWindowWithNoKillReadsNoneAndNoLostReason(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        var window = fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).unwrap();

        assertThat(window.kills()).isEqualTo(WindowKills.NONE);
        assertThat(window.kills().lostReason().isPresent()).isFalse();
    }
}
