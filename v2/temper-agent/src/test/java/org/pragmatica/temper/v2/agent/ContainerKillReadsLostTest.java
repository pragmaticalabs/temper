package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.window.Window;
import org.pragmatica.temper.v2.agent.window.WindowSample;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// C-R1-OOM-ATTRIB. INVARIANT: if the kernel kills anything in the cgroups holding the job containers of temper's rootless docker
/// during a job's window, that job ends `LOST(host-oom)`, never `RED` or `ACCEPT`. Over the layout rehearsed on r1: the containers
/// sit in `app.slice/<64-hex id>`, a sibling of `app.slice/temper-docker.service`, so a read of the docker unit's own cgroup never
/// sees them. Lapses when #256 (the systemd cgroup driver) lands: containers then sit under a unit the window already reads.
class ContainerKillReadsLostTest {
    private static final Exit FAILED = Exit.Exited.exited(1);
    private static final List<String> OWN = List.of("temper.slice/temper-job-7.service");
    private static final String GROUP = WindowFixture.R1_DOCKER_GROUP;
    private static final String ENTER = "Thu 2026-12-03 09:00:00 UTC";
    private static final String CONTAINER = "779c5590358e35e47a85aced52123b10ab582f69990ab65bd9dd1c52411e645c";
    private static final String MEMCG_LINE = "Memory cgroup out of memory: Killed process 16892 (tail) total-vm:1997240kB\n";

    /// Job B's container is killed during job A's window: A's own unit and the docker unit stay at zero.
    private static WindowFixture host(Path root) {
        return WindowFixture.under(root)
                            .vmstat(10)
                            .root("user.slice", 4, 4)
                            .root("temper.slice", 1, 1)
                            .queueLocal(0)
                            .docker(0, ENTER, GROUP, 0)
                            .serviceEvents(GROUP, 0, 0)
                            .beside(GROUP, CONTAINER, 0, 0)
                            .own(OWN.getFirst(), 0, 0);
    }

    private static WindowKills closed(WindowFixture fixture, Exit exit) {
        var baseline = fixture.reader().baseline().unwrap();

        return closedAfter(fixture, baseline, exit);
    }

    private static WindowKills closedAfter(WindowFixture fixture, WindowSample baseline, Exit exit) {
        return fixture.reader().close(baseline, OWN, exit).unwrap().kills();
    }

    /// The input as the brief states it: only the container's cgroup moves (and the `app.slice` that holds it).
    @Test
    void aContainerKilledBesideTheDockerUnitReadsHostOom(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.beside(GROUP, CONTAINER, 0, 1).serviceEvents(GROUP, 0, 1);
        var kills = closedAfter(fixture, baseline, FAILED);

        assertThat(kills).isEqualTo(WindowKills.HOST_OOM);
        assertThat(kills.lostReason().unwrap()).isEqualTo(LostReason.HOST_OOM);
    }

    /// The kernel's own counters for a container killed by its own `--memory` cap (`oom_memcg=<id>`): the global counter and
    /// `temper.slice` (hierarchical) count it, no limit event is on `temper.slice` itself, and the job's own unit is quiet.
    /// At main this reads `other`, which leaves the run's own outcome: job A would end RED or ACCEPT.
    @Test
    void aContainerKilledByItsOwnCapReadsHostOomNotOther(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(11).root("temper.slice", 2, 2).beside(GROUP, CONTAINER, 1, 1).serviceEvents(GROUP, 1, 1);

        assertThat(closedAfter(fixture, baseline, FAILED)).isEqualTo(WindowKills.HOST_OOM);
    }

    /// The r1 kernel line `oom_memcg=/temper.slice task_memcg=.../app.slice/<id>`: the limit event is `temper.slice`'s own. A kill
    /// in the docker service is a non-own kill first; `queue-oom` is the table's later row.
    @Test
    void aContainerKilledByTheQueueCapReadsHostOom(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(11).root("temper.slice", 2, 2).queueLocal(1).beside(GROUP, CONTAINER, 0, 1).serviceEvents(GROUP, 0, 1);

        assertThat(closedAfter(fixture, baseline, FAILED)).isEqualTo(WindowKills.HOST_OOM);
    }

    /// The journal tie-break does not already cover it: its line is the global `Out of memory:` one, and the container's kill
    /// line (`Memory cgroup out of memory:`, `task_memcg` in `app.slice/<id>`) is a different shape. Over the container's counters
    /// the kill is read from them, not from the line.
    @Test
    void theMemcgJournalLineDoesNotAlreadyCoverAContainerKill(@TempDir Path root) {
        var fixture = host(root).journal(MEMCG_LINE);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.beside(GROUP, CONTAINER, 0, 1).serviceEvents(GROUP, 0, 1);

        assertThat(closedAfter(fixture, baseline, FAILED)).isEqualTo(WindowKills.HOST_OOM);
    }

    /// [guess] the ruling's "anything in the docker user service's cgroup": a kill of a non-docker unit in that `app.slice` counts.
    @Test
    void aNonDockerUnitKilledInTheSameAppSliceReadsHostOom(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.beside(GROUP, "job-sib.service", 0, 1).serviceEvents(GROUP, 0, 1);

        assertThat(closedAfter(fixture, baseline, FAILED)).isEqualTo(WindowKills.HOST_OOM);
    }

    /// [guess] the other side of the same reading: the read is the cgroup that holds the docker unit, not its whole user manager,
    /// so a kill outside `app.slice` (the manager's `session.slice`) moves no counter the window reads.
    @Test
    void aKillOutsideTheDockerServicesAppSliceIsNotCounted(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(11).root("temper.slice", 2, 2).own("temper.slice/user@1001.service/session.slice", 1, 1);

        assertThat(closedAfter(fixture, baseline, FAILED)).isEqualTo(WindowKills.OTHER);
    }

    /// The job's own unit is outside the docker user service; its kill stays an own kill, and a quiet service adds nothing.
    @Test
    void theJobsOwnKillStaysOwnAndIsNotDoubleCounted(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(11).root("temper.slice", 2, 2).own(OWN.getFirst(), 1, 1);

        assertThat(closedAfter(fixture, baseline, Exit.Oom.oom())).isEqualTo(WindowKills.OWN);
    }

    /// dockerd's own kill is still the standing dependency's, not a container's: the service's kill that is the unit's adds no more.
    @Test
    void theDockerUnitsOwnKillStaysStandingOom(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(11).root("temper.slice", 2, 2).docker(0, ENTER, GROUP, 1).serviceEvents(GROUP, 0, 1);

        assertThat(closedAfter(fixture, baseline, FAILED)).isEqualTo(WindowKills.STANDING_OOM);
    }

    /// C-V273-R1 item 1: the job's own unit AND a neighbour container are both killed in one window. Through the production
    /// `WindowReader` and `WindowTable` (`close`), the own kill must not mask the neighbour's: the verdict is `LOST(host-oom)`.
    @Test
    void ownUnitAndANeighbourBothKilledInOneWindowReadHostOomAndLost(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(11).root("temper.slice", 2, 2).own(OWN.getFirst(), 1, 1)
               .beside(GROUP, CONTAINER, 0, 1).serviceEvents(GROUP, 0, 1);
        var window = fixture.reader().close(baseline, OWN, Exit.Oom.oom()).unwrap();

        assertThat(window.kills()).isEqualTo(WindowKills.HOST_OOM);
        assertThat(verdict(window, Exit.Oom.oom())).isEqualTo("LOST(host-oom)");
    }

    @Test
    void aWindowWithNoKillStaysNone(@TempDir Path root) {
        assertThat(closed(host(root), FAILED)).isEqualTo(WindowKills.NONE);
    }

    /// The service's counter follows the unit's rule: a restart of the unit may begin its cgroup again at zero (the end is the
    /// delta); without a restart a lower end is a failure, never a delta.
    @Test
    void theServiceCounterResetsLikeTheUnitsAndOtherwiseNeverGoesBackwards(@TempDir Path root) {
        var fixture = host(root).docker(0, ENTER, GROUP, 0).serviceEvents(GROUP, 0, 5);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.serviceEvents(GROUP, 0, 2);
        assertThat(fixture.reader().close(baseline, OWN, FAILED).isFailure()).isTrue();

        fixture.docker(1, ENTER, GROUP, 0).serviceEvents(GROUP, 0, 2);
        var window = fixture.reader().close(baseline, OWN, FAILED).unwrap();
        assertThat(window.deltas().serviceOomKill()).isEqualTo(2);
        assertThat(window.kills()).isEqualTo(WindowKills.DOCKER_RESTART);
    }

    /// A service cgroup that cannot be read is a failure of the close, never "no kills" (as every host read).
    @Test
    void aServiceCgroupThatIsGoneFailsTheCloseNeverReadsZero(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.ownGone(WindowFixture.parentOf(GROUP).substring(1));

        assertThat(fixture.reader().close(baseline, OWN, FAILED).isFailure()).isTrue();
    }

    /// C-R1-OOM-ATTRIB-2: the `app.slice` counter is hierarchical, so a killed container's own cgroup vanishing with it loses
    /// nothing. Verdict mapping, unchanged: `VerdictRules.lostInWindow` (VerdictRules.java:159-165, `wouldNotPass` :113) turns a window's `lostReason`
    /// into LOST only for a run that would not pass; `CauseTable.oom` (CauseTable.java:80) names host-oom an oom cause.

    @Test
    void aRedJobWhoseNeighbourContainerVanishedKilledReadsLostHostOom(@TempDir Path root) {
        var window = vanishedKill(root, 1);

        assertThat(window.kills()).isEqualTo(WindowKills.HOST_OOM);
        assertThat(verdict(window, Exit.Exited.exited(1))).isEqualTo("LOST(host-oom)");
    }

    @Test
    void aGreenJobInTheSameWindowStaysPassed(@TempDir Path root) {
        var window = vanishedKill(root, 1);

        assertThat(window.kills()).isEqualTo(WindowKills.HOST_OOM);
        assertThat(verdict(window, Exit.Exited.exited(0))).isEqualTo("PASSED");
    }

    @Test
    void aRedJobWithNoServiceKillStaysRed(@TempDir Path root) {
        var window = vanishedKill(root, 0);

        assertThat(window.kills()).isEqualTo(WindowKills.NONE);
        assertThat(verdict(window, Exit.Exited.exited(1))).isEqualTo("FAILED(rc)");
    }

    /// The container's `<id>` cgroup is created and gone inside the window, so only the hierarchical `app.slice` counter shows it.
    private static Window vanishedKill(Path root, long kills) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.beside(GROUP, CONTAINER, 0, kills).serviceEvents(GROUP, 0, kills).goneBeside(GROUP, CONTAINER);

        return fixture.reader().close(baseline, OWN, FAILED).unwrap();
    }

    private static String verdict(Window window, Exit exit) {
        var at = UtcInstant.utcInstant("2026-12-02T10:00:00Z").unwrap();
        var rc = exit instanceof Exit.Exited exited ? Option.some(exited.rc()) : Option.<Integer>none();
        var record = TicketRecord.ticketRecord(TicketId.ticketId("t00000000001").unwrap(),
                                               Option.none(),
                                               "host-1",
                                               1,
                                               "agent-1",
                                               at,
                                               Option.some(at),
                                               Option.some(at),
                                               Option.some(at),
                                               Option.none(),
                                               exit,
                                               rc,
                                               false,
                                               window.kills(),
                                               window.deltas(),
                                               Counts.counts(Counts.PluginCount.pluginCount(1, 0), Counts.PluginCount.pluginCount(0, 0)),
                                               ManifestResult.unspecified(),
                                               Summary.empty(),
                                               Option.none(),
                                               Option.none(),
                                               Option.none(),
                                               Option.none()).unwrap();

        return VerdictRules.verdict(record).unwrap().text();
    }
}
