package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import static org.assertj.core.api.Assertions.assertThat;

/// #354, end to end over the production wiring (`AgentMain` builds the window and the unit vector): a job that went over its own `MemoryMax` ended `oom`, its unit's cgroup was already gone at the seal and the unit
/// had left the copy of its `memory.events` in `<out>/<id>`. The sealed record carries the run's own window and a window that was read, never `host-oom` and never `unreadable`. A wiring that does not read the copy
/// (`AgentMain` passing no `out`) seals `unreadable`, which `VerdictRules` reads as `LOST(host-oom)`.
class OwnOomIsSealedAsOwnThroughTheProductionWiringTest {
    private static final String COPY = "low 0\nhigh 0\nmax 4\noom 1\noom_kill 1\noom_group_kill 0\n";

    @Test
    void anOwnBudgetOomWhoseCgroupIsGoneAtSealIsSealedAsTheJobsOwnOom(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var record = SealedRealRun.record(root,
                                          state,
                                          hostRoot,
                                          UnitShowFixture.ended("oom-kill", "killed", 9),
                                          host -> host.ownGone(SealFixture.JOB).root("temper.slice", 2, 2),
                                          out -> ReportFixture.text(out.resolve(UnitArgv.OWN_EVENTS), COPY));

        assertThat(record.exit()).isEqualTo(Exit.Oom.oom());
        assertThat(record.window()).isEqualTo(WindowKills.OWN);
        assertThat(record.cause().or("")).doesNotContain("window unreadable");
    }
}
