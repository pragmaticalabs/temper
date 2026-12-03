package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.window.DockerMark;
import org.pragmatica.temper.v2.agent.window.EventCounts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// The window's reads (D845-848, S34-39): what the baseline holds, how the end becomes deltas, and the fake `systemctl` and
/// cgroup files they come from. Unit twins of the host rows (G8); the host rows stay.
class WindowReaderTest {
    private static final Exit FAILED = Exit.Exited.exited(1);
    private static final String JOB = "temper.slice/temper-job-7.service";
    private static final String ISO = "temper.slice/temper-iso-7.slice";

    private static WindowFixture host(Path root) {
        return WindowFixture.under(root).vmstat(10).root("user.slice", 4, 0).root("temper.slice", 1, 1).queueLocal(2)
                            .docker(3, "Thu 2026-12-03 09:00:00 UTC", WindowFixture.DOCKER_GROUP, 5).own(JOB, 0, 0);
    }

    @Test
    void theBaselineHoldsEveryInputAndTheInstantItWasReadAt(@TempDir Path root) {
        var baseline = host(root).reader().baseline().unwrap();

        assertThat(baseline.at().value()).isEqualTo(WindowFixture.START);
        assertThat(baseline.vmstat()).isEqualTo(10);
        assertThat(baseline.roots()).containsOnlyKeys("user.slice", "temper.slice")
                                    .containsEntry("user.slice", EventCounts.eventCounts(4, 0))
                                    .containsEntry("temper.slice", EventCounts.eventCounts(1, 1));
        assertThat(baseline.queueOomLocal()).isEqualTo(2);
        assertThat(baseline.docker()).isEqualTo(DockerMark.dockerMark(5, 3, "Thu 2026-12-03 09:00:00 UTC"));
    }

    @Test
    void theDockerUnitIsReadWithSystemctlUserShow(@TempDir Path root) {
        var fixture = host(root);

        fixture.reader().baseline().unwrap();

        assertThat(fixture.showCalls()).hasSize(1);
        assertThat(fixture.showCalls().getFirst()).startsWith("systemctl").contains("--user", "show", "temper-docker.service");
    }

    @Test
    void aRootChildWithoutMemoryEventsIsSkipped(@TempDir Path root) {
        var baseline = host(root).bareRoot("dev-hugepages.mount").reader().baseline().unwrap();

        assertThat(baseline.roots()).doesNotContainKey("dev-hugepages.mount");
    }

    @Test
    void theEndBecomesEndMinusBaselineAtEveryInput(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(15).root("user.slice", 7, 2).root("temper.slice", 4, 3).queueLocal(5)
               .docker(3, "Thu 2026-12-03 09:00:00 UTC", WindowFixture.DOCKER_GROUP, 9).own(JOB, 1, 2);
        var deltas = fixture.reader().close(baseline, List.of(JOB), FAILED).unwrap().deltas();

        assertThat(deltas.vmstatOomKill()).isEqualTo(5);
        assertThat(deltas.rootChildren()).extracting("name", "oomKill", "oom")
                                         .containsExactly(tuple("temper.slice", 3L, 2L),
                                                          tuple("user.slice", 3L, 2L));
        assertThat(deltas.queueOomLocal()).isEqualTo(3);
        assertThat(deltas.depOomKill()).isEqualTo(4);
        assertThat(deltas.ownOom()).isEqualTo(1);
        assertThat(deltas.ownOomKill()).isEqualTo(2);
        assertThat(deltas.dockerRestarted()).isFalse();
        assertThat(deltas.journalGlobalKill()).isFalse();
    }

    @Test
    void aRootChildAbsentFromTheBaselineCountsFromZero(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.root("init.scope", 3, 3).own(JOB, 0, 0);
        var deltas = fixture.reader().close(baseline, List.of(JOB), FAILED).unwrap().deltas();

        assertThat(deltas.rootChildren()).filteredOn(child -> child.name().equals("init.scope"))
                                         .extracting("oomKill").containsExactly(3L);
    }

    @Test
    void aCounterBelowItsBaselineIsACgroupRecreatedAndCountsFromZero(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.root("user.slice", 2, 0).own(JOB, 0, 0);
        var deltas = fixture.reader().close(baseline, List.of(JOB), FAILED).unwrap().deltas();

        assertThat(deltas.rootChildren()).filteredOn(child -> child.name().equals("user.slice"))
                                         .extracting("oomKill").containsExactly(2L);
    }

    @Test
    void nrestartsChangedReadsDockerRestartAndRowOnePrecedes(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.docker(4, "Thu 2026-12-03 09:00:00 UTC", WindowFixture.DOCKER_GROUP, 0).own(JOB, 1, 1);
        var window = fixture.reader().close(baseline, List.of(JOB), Exit.Oom.oom()).unwrap();

        assertThat(window.deltas().dockerRestarted()).isTrue();
        assertThat(window.kills()).isEqualTo(WindowKills.DOCKER_RESTART);
    }

    @Test
    void activeEnterTimestampChangedReadsDockerRestart(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.docker(3, "Thu 2026-12-03 10:05:00 UTC", WindowFixture.DOCKER_GROUP, 5).own(JOB, 0, 0);

        assertThat(fixture.reader().close(baseline, List.of(JOB), FAILED).unwrap().kills()).isEqualTo(WindowKills.DOCKER_RESTART);
    }

    @Test
    void aKillInTheDockerUnitsCgroupReadsStandingOom(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.docker(3, "Thu 2026-12-03 09:00:00 UTC", WindowFixture.DOCKER_GROUP, 6).own(JOB, 0, 0);

        assertThat(fixture.reader().close(baseline, List.of(JOB), FAILED).unwrap().kills()).isEqualTo(WindowKills.STANDING_OOM);
    }

    @Test
    void anInactiveDockerUnitHasNoCgroupAndNoKills(@TempDir Path root) {
        var fixture = host(root).docker(3, "Thu 2026-12-03 09:00:00 UTC", "", 0);

        var baseline = fixture.reader().baseline().unwrap();

        assertThat(baseline.docker()).isEqualTo(DockerMark.dockerMark(0, 3, "Thu 2026-12-03 09:00:00 UTC"));
    }

    @Test
    void anIsolatedJobsOwnIsItsUnitAndItsIsoSliceSummed(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.own(JOB, 0, 0).own(ISO, 1, 1);
        var window = fixture.reader().close(baseline, List.of(JOB, ISO), Exit.Oom.oom()).unwrap();

        assertThat(window.deltas().ownOom()).isEqualTo(1);
        assertThat(window.deltas().ownOomKill()).isEqualTo(1);
        assertThat(window.kills()).isEqualTo(WindowKills.OWN);
    }

    @Test
    void withoutTheIsoSliceInTheOwnSetTheContainerKillReadsOomd(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.own(JOB, 0, 0).own(ISO, 1, 1);

        assertThat(fixture.reader().close(baseline, List.of(JOB), Exit.Oom.oom()).unwrap().kills()).isEqualTo(WindowKills.OOMD);
    }

    @Test
    void anOwnCgroupThatIsGoneIsAFailureNeverZeroKills(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(fixture.reader().close(baseline, List.of("temper.slice/temper-job-8.service"), Exit.Oom.oom()).isFailure()).isTrue();
    }

    @Test
    void systemctlThatExitsNonZeroFailsTheRead(@TempDir Path root) {
        var fixture = host(root).showFails(1, "Failed to connect to bus");

        assertThat(fixture.reader().baseline().isFailure()).isTrue();
    }

    @Test
    void aMissingVmstatFileFailsTheRead(@TempDir Path root) {
        var fixture = WindowFixture.under(root).root("user.slice", 4, 0).queueLocal(2).dockerQuiet();

        assertThat(fixture.reader().baseline().isFailure()).isTrue();
    }
}
