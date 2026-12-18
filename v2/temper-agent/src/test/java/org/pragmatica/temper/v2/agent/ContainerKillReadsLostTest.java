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

/// C-R1-OOM-ATTRIB, restated by I-W2 (C-364). INVARIANT: if the kernel kills anything in a cgroup beside the docker unit that holds no job unit (a job container that is still there when the window is read) during a job's
/// window, that job ends `LOST(host-oom)`, never `RED` or `ACCEPT`. The cgroup that holds the docker unit holds every job unit, so its own counter is not read (it showed a job's own kill as a kill beside docker, #364 A): a
/// container whose cgroup is gone before the read is NOT seen any more (pinned below). Over the layout rehearsed on r1: the containers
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
        return fixture.reader().close(baseline, fixture.ownOf(OWN), exit).unwrap().kills();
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

    private static final String APP = WindowFixture.R1_DOCKER_GROUP.substring(1, WindowFixture.R1_DOCKER_GROUP.lastIndexOf('/'));

    private static WindowKills closedWithOwn(WindowFixture fixture, WindowSample baseline, List<String> own, Exit exit) {
        return fixture.reader().close(baseline, fixture.ownOf(own), exit).unwrap().kills();
    }

    /// I-W2 by containment (v365a P1a): a sibling of the docker unit that holds a job unit one level down, with that job's own kill in it, is refused whatever its name; the kill is the job's own, never `host-oom`.
    @Test
    void aSiblingHoldingAJobUnitOneLevelDownIsRefusedWhateverItsName(@TempDir Path root) {
        var nested = APP + "/wrapper.service/temper-job-9.service";
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(11).root("temper.slice", 2, 2).beside(GROUP, "wrapper.service", 0, 1).own(nested, 1, 1).serviceEvents(GROUP, 0, 1);

        assertThat(closedWithOwn(fixture, baseline, List.of(nested), Exit.Oom.oom())).isEqualTo(WindowKills.OWN);
    }

    /// The same two levels down: containment is the subtree, not the child.
    @Test
    void aSiblingHoldingAJobUnitTwoLevelsDownIsRefusedWhateverItsName(@TempDir Path root) {
        var nested = APP + "/wrapper.service/inner.slice/temper-job-9.service";
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(11).root("temper.slice", 2, 2).beside(GROUP, "wrapper.service", 0, 1)
               .own(APP + "/wrapper.service/inner.slice", 0, 1).own(nested, 1, 1).serviceEvents(GROUP, 0, 1);

        assertThat(closedWithOwn(fixture, baseline, List.of(nested), Exit.Oom.oom())).isEqualTo(WindowKills.OWN);
    }

    /// The guard stays green: a job-free sibling killed beside a job-holding one still reads `host-oom`.
    @Test
    void aJobFreeSiblingStillReadsHostOomBesideAJobHoldingOne(@TempDir Path root) {
        var nested = APP + "/wrapper.service/temper-job-9.service";
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(11).root("temper.slice", 2, 2).beside(GROUP, "wrapper.service", 0, 0).own(nested, 0, 0)
               .beside(GROUP, CONTAINER, 0, 1).serviceEvents(GROUP, 0, 1);

        assertThat(closedWithOwn(fixture, baseline, List.of(nested), FAILED)).isEqualTo(WindowKills.HOST_OOM);
    }

    /// C-364 ruling: the comparison cgroups are the exact complement of the path from the root to the job units, so a sibling of `app.slice` under the user manager (its `session.slice`) holds no job unit and its kill is a real one.
    @Test
    void aKillInASiblingOfTheJobUnitsSliceUnderTheUserManagerReadsHostOom(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(11).root("temper.slice", 2, 2).own("temper.slice/user@1001.service/session.slice", 1, 1);

        assertThat(closedAfter(fixture, baseline, FAILED)).isEqualTo(WindowKills.HOST_OOM);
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
        var window = fixture.reader().close(baseline, fixture.ownOf(OWN), Exit.Oom.oom()).unwrap();

        assertThat(window.kills()).isEqualTo(WindowKills.HOST_OOM);
        assertThat(verdict(window, Exit.Oom.oom())).isEqualTo("LOST(host-oom)");
    }

    @Test
    void aWindowWithNoKillStaysNone(@TempDir Path root) {
        assertThat(closed(host(root), FAILED)).isEqualTo(WindowKills.NONE);
    }

    /// I-W2, the failure input of #364 A in the reader's own terms: the holder's hierarchical counter shows the job's own kill (and would show every other job's), and nothing beside the docker unit moved. The holder is
    /// not read, so the kill is the job's own.
    @Test
    void aKillThatShowsOnlyInTheCounterOfTheCgroupHoldingTheDockerUnitIsNotBesideDocker(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(11).serviceEvents(GROUP, 1, 1).own(OWN.getFirst(), 1, 1);
        var window = fixture.reader().close(baseline, fixture.ownOf(OWN), Exit.Oom.oom()).unwrap();

        assertThat(window.deltas().serviceOomKill()).isZero();
        assertThat(window.kills()).isEqualTo(WindowKills.OWN);
    }

    /// A cgroup beside the docker unit is read one by one: the one that was made again under its name (a unit that restarted) counts what it holds now, and one that is not read at the end is dropped. A decrease is never a failure and never a negative delta.
    @Test
    void aBesideCgroupMadeAgainUnderItsNameCountsWhatItHoldsAndNeverGoesBackwards(@TempDir Path root) {
        var fixture = host(root).beside(GROUP, CONTAINER, 0, 5);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.beside(GROUP, CONTAINER, 0, 2);
        var window = fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).unwrap();
        assertThat(window.deltas().serviceOomKill()).isEqualTo(2);
        assertThat(window.kills()).isEqualTo(WindowKills.HOST_OOM);
    }

    /// The docker unit's own cgroup is not a cgroup beside it: its kills are `dep` (row 4) and its restart resets it, so it is not summed here.
    @Test
    void theDockerUnitsOwnCgroupIsNotCountedBesideItself(@TempDir Path root) {
        var fixture = host(root).docker(0, ENTER, GROUP, 0);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.docker(1, ENTER, GROUP, 3);
        var window = fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).unwrap();
        assertThat(window.deltas().serviceOomKill()).isZero();
        assertThat(window.kills()).isEqualTo(WindowKills.DOCKER_RESTART);
    }

    /// I-W2: a job unit or an iso slice in the holder is a cgroup that holds a job unit; its kill is that job's own, never a kill beside docker.
    @Test
    void aJobUnitOrIsoSliceInTheHolderIsNotACgroupBesideDocker(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(11).beside(GROUP, "temper-job-t00000000009.service", 1, 1).beside(GROUP, "temper-iso-t00000000009.slice", 1, 1);
        var window = fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).unwrap();
        assertThat(window.deltas().serviceOomKill()).isZero();
        assertThat(window.kills()).isEqualTo(WindowKills.OTHER);
    }

    /// A service cgroup that cannot be read is a failure of the close, never "no kills" (as every host read).
    @Test
    void aServiceCgroupThatIsGoneFailsTheCloseNeverReadsZero(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.goneHolder(GROUP);

        assertThat(fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).isFailure()).isTrue();
    }

    /// C-R1-OOM-ATTRIB-2, given up by I-W2 and accepted as a stated loss by the CTO (C-364, #256): the holder's hierarchical `app.slice` counter kept a killed container's kill after the container's own cgroup vanished, but the holder
    /// holds every job unit, so it is no comparison counter. A container that is gone before the window is read is not seen: the global counter moved and no counted cgroup shows it, so the window is `other` and a red job stays red.
    /// Lapses when #256 (the systemd cgroup driver) puts the containers under a unit the window reads.
    @Test
    void aRedJobWhoseNeighbourContainerVanishedKilledReadsOtherNotLostUntil256(@TempDir Path root) {
        var window = vanishedKill(root, 1);

        assertThat(window.kills()).as("#256: a container whose cgroup is gone is a stated loss, read as other").isEqualTo(WindowKills.OTHER);
        assertThat(verdict(window, Exit.Exited.exited(1))).isEqualTo("FAILED(rc)");
    }

    @Test
    void aGreenJobInTheSameWindowStaysPassed(@TempDir Path root) {
        var window = vanishedKill(root, 1);

        assertThat(window.kills()).isEqualTo(WindowKills.OTHER);
        assertThat(verdict(window, Exit.Exited.exited(0))).isEqualTo("PASSED");
    }

    @Test
    void aRedJobWithNoServiceKillStaysRed(@TempDir Path root) {
        var window = vanishedKill(root, 0);

        assertThat(window.kills()).isEqualTo(WindowKills.NONE);
        assertThat(verdict(window, Exit.Exited.exited(1))).isEqualTo("FAILED(rc)");
    }

    /// The container's `<id>` cgroup is created and gone inside the window; the holder's hierarchical counter shows it, and the window does not read that counter.
    private static Window vanishedKill(Path root, long kills) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(10 + kills).beside(GROUP, CONTAINER, 0, kills).serviceEvents(GROUP, 0, kills).goneBeside(GROUP, CONTAINER);

        return fixture.reader().close(baseline, fixture.ownOf(OWN), FAILED).unwrap();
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
                                               Option.none(),
                                               Option.none(),
                                               Option.none(),
                                               Option.none(),
                                               Option.none(),
                                               Option.none()).unwrap();

        return VerdictRules.verdict(record).unwrap().text();
    }
}
