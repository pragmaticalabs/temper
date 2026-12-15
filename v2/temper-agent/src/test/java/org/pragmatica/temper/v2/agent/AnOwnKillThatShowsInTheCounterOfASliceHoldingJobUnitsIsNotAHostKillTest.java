package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import static org.assertj.core.api.Assertions.assertThat;

/// I-W2 (C-364, scope): `host-oom` is derived ONLY from counters of cgroups that contain no job unit. The cgroup that holds `temper-docker.service` (`app.slice`) also holds every `temper-job-<id>.service`, so its hierarchical
/// `oom_kill` counts a job's own kill (probe `ieqssk3bge2o`: `service_oom_kill 1, own_oom_kill 1, dep 0`, sealed `host-oom`). Through the production wiring, with the job's own kill shown in the copy and in that counter.
class AnOwnKillThatShowsInTheCounterOfASliceHoldingJobUnitsIsNotAHostKillTest {
    private static final String COPY_OWN_OOM = "low 0\nhigh 0\nmax 4\noom 1\noom_kill 1\noom_group_kill 0\n";
    private static final String COPY_NONE = "low 0\nhigh 0\nmax 0\noom 0\noom_kill 0\noom_group_kill 0\n";

    @Test
    void anOwnKillThatAlsoShowsInTheCounterOfTheSliceHoldingTheDockerUnitSealsTheJobsOwnOutcomeNotHostOom(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        var record = SealedRealRun.record(root,
                                          state,
                                          hostRoot,
                                          UnitShowFixture.ended("oom-kill", "killed", 9),
                                          host -> host.ownGone(SealFixture.JOB).vmstat(11).root("temper.slice", 2, 2).serviceEvents(WindowFixture.DOCKER_GROUP, 1, 6),
                                          out -> ReportFixture.text(out.resolve("own-memory.events"), COPY_OWN_OOM));

        assertThat(record.exit()).isEqualTo(Exit.Oom.oom());
        assertThat(record.window()).as("the job's kill is the job's own, whatever app.slice's hierarchical counter says").isEqualTo(WindowKills.OWN);
    }

    /// The other half, green today and to stay green: a kill in that slice that no job unit and not docker explains (the copy shows none) is a real host kill.
    @Test
    void aRealKillInASliceHoldingNoJobUnitThatNoJobExplainsStillSealsHostOom(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        var record = SealedRealRun.record(root,
                                          state,
                                          hostRoot,
                                          UnitShowFixture.ended("oom-kill", "killed", 9),
                                          host -> host.ownGone(SealFixture.JOB).vmstat(11).root("user.slice", 5, 1).serviceEvents(WindowFixture.DOCKER_GROUP, 1, 6),
                                          out -> ReportFixture.text(out.resolve("own-memory.events"), COPY_NONE));

        assertThat(record.window()).isEqualTo(WindowKills.HOST_OOM);
    }
}
