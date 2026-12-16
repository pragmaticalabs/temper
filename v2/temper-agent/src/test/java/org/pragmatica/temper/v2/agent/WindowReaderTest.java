package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.window.DockerMark;
import org.pragmatica.temper.v2.agent.window.EventCounts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.pragmatica.temper.v2.agent.DeniedHost.denied;
import static org.pragmatica.temper.v2.agent.DeniedHost.listingDenied;
import static org.pragmatica.temper.v2.agent.DeniedHost.message;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;


/// The window's reads (D845-848, S34-39): what the baseline holds, how the end becomes deltas, and the fake `systemctl` and
/// cgroup files they come from. Unit twins of the host rows (G8); the host rows stay.
class WindowReaderTest {
    private static final Exit FAILED = Exit.Exited.exited(1);
    private static final String JOB = "temper.slice/temper-job-7.service";
    private static final String ISO = "temper.slice/temper-iso-7.slice";

    private static WindowFixture host(Path root) {
        return WindowFixture.under(root)
                            .vmstat(10)
                            .root("user.slice", 4, 0)
                            .root("temper.slice", 1, 1)
                            .queueLocal(2)
                            .docker(3, "Thu 2026-12-03 09:00:00 UTC", WindowFixture.DOCKER_GROUP, 5)
                            .beside(WindowFixture.DOCKER_GROUP, "c1", 0, 2)
                            .own(JOB, 0, 0);
    }

    @Test
    void theBaselineHoldsEveryInputAndTheInstantItWasReadAt(@TempDir Path root) {
        var baseline = host(root).reader().baseline().unwrap();

        assertThat(baseline.at().value()).isEqualTo(WindowFixture.START);
        assertThat(baseline.vmstat()).isEqualTo(10);
        assertThat(baseline.roots().counters()).containsOnlyKeys("user.slice")
                  .containsEntry("user.slice",
                                 EventCounts.eventCounts(4, 0));
        assertThat(baseline.beside().counters()).containsOnlyKeys("c1").containsEntry("c1", EventCounts.eventCounts(2, 0));
        assertThat(baseline.queueOomLocal()).isEqualTo(2);
        assertThat(baseline.docker()).isEqualTo(DockerMark.dockerMark(5, 3, "Thu 2026-12-03 09:00:00 UTC"));
    }

    @Test
    void theDockerUnitIsReadWithSystemctlUserShow(@TempDir Path root) {
        var fixture = host(root);

        fixture.reader().baseline().unwrap();
        assertThat(fixture.showCalls()).hasSize(3);
        assertThat(fixture.showCalls()).allSatisfy(call -> assertThat(call).startsWith("systemctl")
                                                                     .contains("--user",
                                                                               "show",
                                                                               "temper-docker.service",
                                                                               "--value"));
        assertThat(fixture.showCalls()
                          .stream()
                          .flatMap(List::stream)
                          .filter(argument -> argument.startsWith("--property="))).containsExactlyInAnyOrder("--property=NRestarts",
                                                                                                             "--property=ActiveEnterTimestamp",
                                                                                                             "--property=ControlGroup");
    }

    @Test
    void aRootChildWithoutMemoryEventsIsSkipped(@TempDir Path root) {
        var baseline = host(root).bareRoot("dev-hugepages.mount").reader().baseline().unwrap();

        assertThat(baseline.roots().counters()).doesNotContainKey("dev-hugepages.mount");
    }

    @Test
    void theEndBecomesEndMinusBaselineAtEveryInput(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(15)
               .root("user.slice", 7, 2)
               .root("temper.slice", 4, 3)
               .queueLocal(5)
               .docker(3, "Thu 2026-12-03 09:00:00 UTC", WindowFixture.DOCKER_GROUP, 9)
               .beside(WindowFixture.DOCKER_GROUP, "c1", 1, 6)
               .own(JOB, 1, 2);
        var deltas = fixture.reader().close(baseline, fixture.ownOf(List.of(JOB)), FAILED).unwrap().deltas();

        assertThat(deltas.vmstatOomKill()).isEqualTo(5);
        assertThat(deltas.rootChildren()).extracting("name", "oomKill", "oom")
                  .containsExactly(tuple("user.slice", 3L, 2L));
        assertThat(deltas.queueOomLocal()).isEqualTo(3);
        assertThat(deltas.depOomKill()).isEqualTo(4);
        assertThat(deltas.serviceOomKill()).isEqualTo(4);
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
        var deltas = fixture.reader().close(baseline, fixture.ownOf(List.of(JOB)), FAILED).unwrap().deltas();

        assertThat(deltas.rootChildren()).filteredOn(child -> child.name()
                                                                   .equals("init.scope"))
                  .extracting("oomKill")
                  .containsExactly(3L);
    }

    /// F216-1 shape A: a descendant (a container's cgroup) that is gone at the seal is counted by its root child, because the
    /// window reads the hierarchical `memory.events` of every root child, never `memory.events.local`. Only the queue's `oom`
    /// is local (row 5). The paths asked pin that choice: a local read of a root child would drop the child as absent.
    @Test
    void everyRootChildIsReadFromTheHierarchicalEventsFileAndOnlyTheQueueFromTheLocalOne(@TempDir Path root) {
        var fixture = host(root);
        var asked = new ArrayList<String>();
        HostFiles recording = new HostFiles() {
            @Override
            public Result<Option<String>> find(String path) {
                asked.add(path);

                return fixture.files()
                              .find(path);
            }

            @Override
            public Result<Boolean> present(String path) {
                return fixture.files()
                              .present(path);
            }
        };

        var baseline = fixture.readerOver(recording).baseline().unwrap();

        assertThat(baseline.roots().counters()).containsOnlyKeys("user.slice");
        assertThat(asked).contains(HostPath.CGROUP_MEMORY_EVENTS.in("user.slice").unwrap())
                  .doesNotContain(HostPath.CGROUP_MEMORY_EVENTS.in("temper.slice").unwrap());
        assertThat(asked).filteredOn(path -> path.endsWith("memory.events.local"))
                  .containsExactly(HostPath.CGROUP_MEMORY_EVENTS_LOCAL.in("temper.slice").unwrap());
    }

    /// F216-1 shape A at the seal: the descendant's directory is gone, its root child's counters carry the kill, the window shows it.
    @Test
    void aKillInADescendantThatIsGoneAtTheSealIsCountedThroughItsRootChild(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(11).root("user.slice", 5, 1).own(JOB, 1, 1);
        var window = fixture.reader().close(baseline, fixture.ownOf(List.of(JOB)), FAILED).unwrap();

        assertThat(window.deltas().vmstatOomKill()).isEqualTo(1);
        assertThat(window.deltas().rootChildren()).extracting("name", "oomKill", "oom")
                  .containsExactly(tuple("user.slice", 1L, 1L));
        assertThat(window.kills()).isEqualTo(WindowKills.OWN);
    }

    /// I-W2: `temper.slice` holds every job unit, so a kill in it that no limit event explains (a global kill that took a job's process: the job's own copy shows the kill) is not read from it: the table sees no `temper.slice` root child.
    @Test
    void aKillInTheQueueSliceWithNoLimitEventIsNotReadAsHostOomFromTheQueueSlice(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.vmstat(11).root("temper.slice", 3, 1).own(JOB, 1, 1);
        var window = fixture.reader().close(baseline, fixture.ownOf(List.of(JOB)), FAILED).unwrap();

        assertThat(window.deltas().rootChildren()).extracting("name").doesNotContain("temper.slice");
        assertThat(window.kills()).isEqualTo(WindowKills.OWN);
    }

    /// F216-1 shape B: a root child present at the baseline (`oom_kill` 4) is gone at the seal and one kill happened in between. No parent reads its counters (the cgroup root has no `memory.events`) and `V`, which counted it,
    /// is no comparison counter any more (I-W2: it counts the job units' kills too), so the kill is in `V` and in no surviving counted root child and reads `other`, not `host-oom`: the attribution this shape lost with the rule
    /// `V > sum k(X)`. A global kill line in the journal still says `host-oom`.
    @Test
    void aRootChildGoneAtTheSealWithAKillInBetweenReadsAsOtherNotHostOom(@TempDir Path root) {
        var fixture = host(root).root("scratch.slice", 4, 1);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.goneRoot("scratch.slice").vmstat(11).own(JOB, 0, 0);
        var window = fixture.reader().close(baseline, fixture.ownOf(List.of(JOB)), FAILED).unwrap();

        assertThat(baseline.roots().counters()).containsKey("scratch.slice");
        assertThat(window.deltas().vmstatOomKill()).isEqualTo(1);
        assertThat(window.deltas().rootChildren()).extracting("name").containsExactly("user.slice");
        assertThat(window.kills()).isEqualTo(WindowKills.OTHER);
    }

    /// The other direction of shape B: a root child that is gone with no kill in between is not an alarm, `V` did not move.
    @Test
    void aRootChildGoneAtTheSealWithNoKillInBetweenReadsAsNone(@TempDir Path root) {
        var fixture = host(root).root("scratch.slice", 4, 1);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.goneRoot("scratch.slice").own(JOB, 0, 0);
        var window = fixture.reader().close(baseline, fixture.ownOf(List.of(JOB)), FAILED).unwrap();

        assertThat(window.deltas().vmstatOomKill()).isZero();
        assertThat(window.kills()).isEqualTo(WindowKills.NONE);
    }

    @Test
    void nrestartsChangedReadsDockerRestartAndRowOnePrecedes(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.docker(4, "Thu 2026-12-03 09:00:00 UTC", WindowFixture.DOCKER_GROUP, 0).own(JOB, 1, 1);
        var window = fixture.reader().close(baseline, fixture.ownOf(List.of(JOB)), Exit.Oom.oom()).unwrap();

        assertThat(window.deltas().dockerRestarted()).isTrue();
        assertThat(window.kills()).isEqualTo(WindowKills.DOCKER_RESTART);
    }

    @Test
    void activeEnterTimestampChangedReadsDockerRestart(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.docker(3, "Thu 2026-12-03 10:05:00 UTC", WindowFixture.DOCKER_GROUP, 5).own(JOB, 0, 0);
        assertThat(fixture.reader().close(baseline, fixture.ownOf(List.of(JOB)), FAILED).unwrap().kills()).isEqualTo(WindowKills.DOCKER_RESTART);
    }

    @Test
    void aKillInTheDockerUnitsCgroupReadsStandingOom(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.docker(3, "Thu 2026-12-03 09:00:00 UTC", WindowFixture.DOCKER_GROUP, 6).own(JOB, 0, 0);
        assertThat(fixture.reader().close(baseline, fixture.ownOf(List.of(JOB)), FAILED).unwrap().kills()).isEqualTo(WindowKills.STANDING_OOM);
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
        var window = fixture.reader().close(baseline, fixture.ownOf(List.of(JOB, ISO)), Exit.Oom.oom()).unwrap();

        assertThat(window.deltas().ownOom()).isEqualTo(1);
        assertThat(window.deltas().ownOomKill()).isEqualTo(1);
        assertThat(window.kills()).isEqualTo(WindowKills.OWN);
    }

    @Test
    void withoutTheIsoSliceInTheOwnSetTheContainerKillReadsOomd(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        fixture.own(JOB, 0, 0).own(ISO, 1, 1);
        assertThat(fixture.reader().close(baseline, fixture.ownOf(List.of(JOB)), Exit.Oom.oom()).unwrap().kills()).isEqualTo(WindowKills.OOMD);
    }

    @Test
    void anOwnCgroupThatIsGoneIsAFailureNeverZeroKills(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(fixture.reader()
                          .close(baseline,
                                 fixture.ownOf(List.of("temper.slice/temper-job-8.service")),
                                 Exit.Oom.oom())
                          .isFailure()).isTrue();
    }

    @Test
    void systemctlThatExitsNonZeroFailsTheRead(@TempDir Path root) {
        var fixture = host(root).showFails(1, "Failed to connect to bus");

        assertThat(fixture.reader().baseline().isFailure()).isTrue();
    }

    /// S2 fix list item 4: a `ControlGroup` is a path of names under the root (`HostPath.in`), never hand-parsed into a path.
    @ParameterizedTest
    @ValueSource(strings = {"/../../etc", "/../proc/self", "/a/../../etc", "//"})
    void aControlGroupThatClimbsOutOfTheRootIsUnreadableNotRead(String controlGroup, @TempDir Path root) {
        var fixture = WindowFixture.under(root)
                                   .vmstat(10)
                                   .root("user.slice", 4, 4)
                                   .queueLocal(0)
                                   .dockerClimbing(controlGroup);
        var read = fixture.reader().baseline();

        assertThat(read.isFailure()).as("baseline with ControlGroup " + controlGroup).isTrue();
        assertThat(message(read)).contains("Cannot read " + controlGroup).contains("not a cgroup name");
    }

    @Test
    void aMissingVmstatFileFailsTheRead(@TempDir Path root) {
        var fixture = WindowFixture.under(root).root("user.slice", 4, 0).queueLocal(2).dockerQuiet();

        assertThat(fixture.reader().baseline().isFailure()).isTrue();
    }

    /// C-S2-HOSTREAD M2: a file or directory that is there and cannot be read is `Unreadable`, which the caller turns into H=0
    /// plus an alarm. It is never "absent": not a skipped root child, not a zero, not "no such file".
    private static void assertUnreadable(Result<?> read, String path) {
        assertThat(read.isFailure()).isTrue();
        assertThat(message(read)).contains("Cannot read " + path).doesNotContain("No such host file");
    }

    private static <T> T deniedFile(WindowFixture fixture, String hostPath, Supplier<T> action) {
        var file = fixture.onDisk(hostPath);

        return denied(file, file, action);
    }

    private static <T> T deniedDirectory(WindowFixture fixture, String hostPath, Supplier<T> action) {
        var file = fixture.onDisk(hostPath);

        return denied(file.getParent(), file, action);
    }

    @Test
    void aVmstatThatCannotBeReadIsUnreadableNotAbsent(@TempDir Path root) {
        var fixture = host(root);
        var read = deniedDirectory(fixture,
                                   HostPath.VMSTAT.path(),
                                   () -> fixture.reader()
                                                .baseline());

        assertUnreadable(read, HostPath.VMSTAT.path());
    }

    @Test
    void aCgroupRootThatCannotBeListedIsUnreadableNotAbsent(@TempDir Path root) {
        var fixture = host(root);
        var cgroupRoot = fixture.onDisk(HostPath.cgroupRoot());
        var read = denied(cgroupRoot,
                          fixture.onDisk(HostPath.CGROUP_MEMORY_EVENTS.in("user.slice").unwrap()),
                          () -> fixture.reader()
                                       .baseline());

        assertUnreadable(read, HostPath.cgroupRoot());
    }

    @Test
    void aRootChildWhoseEventsCannotBeReadIsUnreadableNeverSkipped(@TempDir Path root) {
        var fixture = host(root);
        var read = deniedDirectory(fixture,
                                   HostPath.CGROUP_MEMORY_EVENTS.in("user.slice").unwrap(),
                                   () -> fixture.reader()
                                                .baseline());

        assertUnreadable(read,
                         HostPath.CGROUP_MEMORY_EVENTS.in("user.slice").unwrap());
    }

    /// I-W2 by containment: a root child whose subtree cannot be walked is unreadable, never taken as holding no job unit (and never dropped).
    @Test
    void aRootChildWhoseSubtreeCannotBeWalkedIsUnreadableNeverJobFree(@TempDir Path root) {
        var fixture = host(root).own("user.slice/inner", 0, 0);
        var inner = HostPath.CGROUP_MEMORY_EVENTS.in("user.slice/inner").unwrap();
        var read = deniedDirectory(fixture,
                                   inner,
                                   () -> fixture.reader()
                                                .baseline());

        assertUnreadable(read, HostPath.cgroupRoot() + "/user.slice/inner");
    }

    /// F-A: the root child's `memory.events` reads fine and ONLY the listing of its subdirectories is denied, so the walk (`ComparisonCgroups.holdsJobUnit`) is the one failure there is. The child is not on the docker unit's path (`user.slice`): the holder's sibling walk lists that one too, and would fail first. It is unreadable, never "holds no job unit"
    /// (the mutant that reads a failed walk as job-free turns this red).
    @Test
    void aRootChildWhoseEventsReadButWhoseSubtreeListingIsDeniedIsUnreadableNeverJobFree(@TempDir Path root) {
        var fixture = host(root).root("system.slice", 0, 0);
        var read = listingDenied(fixture.onDisk(HostPath.cgroupRoot() + "/system.slice"),
                                 fixture.onDisk(HostPath.CGROUP_MEMORY_EVENTS.in("system.slice").unwrap()),
                                 () -> fixture.reader()
                                              .baseline());

        assertUnreadable(read, HostPath.cgroupRoot() + "/system.slice");
    }

    @Test
    void aQueueLocalEventsFileThatCannotBeReadIsUnreadableNotAbsent(@TempDir Path root) {
        var fixture = host(root);
        var read = deniedFile(fixture,
                              HostPath.CGROUP_MEMORY_EVENTS_LOCAL.in("temper.slice").unwrap(),
                              () -> fixture.reader()
                                           .baseline());

        assertUnreadable(read,
                         HostPath.CGROUP_MEMORY_EVENTS_LOCAL.in("temper.slice").unwrap());
    }

    @Test
    void anOwnCgroupWhoseEventsCannotBeReadIsUnreadableNotZeroKills(@TempDir Path root) {
        var fixture = host(root);
        var baseline = fixture.reader().baseline().unwrap();
        var read = deniedFile(fixture,
                              HostPath.CGROUP_MEMORY_EVENTS.in(JOB).unwrap(),
                              () -> fixture.reader()
                                           .close(baseline,
                                                  fixture.ownOf(List.of(JOB)),
                                                  Exit.Oom.oom()));

        assertUnreadable(read,
                         HostPath.CGROUP_MEMORY_EVENTS.in(JOB).unwrap());
    }

    @Test
    void theDockerUnitsEventsThatCannotBeReadAreUnreadableNotNoKills(@TempDir Path root) {
        var fixture = host(root);
        var unit = WindowFixture.DOCKER_GROUP.substring(1);
        var read = deniedFile(fixture,
                              HostPath.CGROUP_MEMORY_EVENTS.in(unit).unwrap(),
                              () -> fixture.reader()
                                           .baseline());

        assertUnreadable(read,
                         HostPath.CGROUP_MEMORY_EVENTS.in(unit).unwrap());
    }

    /// Pins the path as the table spells it: `systemctl show` gives the unit's cgroup with a leading slash, and the read must
    /// not carry it into the path (the rooted adapter would normalise `//` away, so only the recorded path shows it).
    @Test
    void theDockerUnitsEventsAreAskedAtTheTablePathWithoutADoubledSlash(@TempDir Path root) {
        var fixture = host(root);
        var asked = new ArrayList<String>();
        HostFiles recording = new HostFiles() {
            @Override
            public Result<Option<String>> find(String path) {
                asked.add(path);

                return fixture.files()
                              .find(path);
            }

            @Override
            public Result<Boolean> present(String path) {
                return fixture.files()
                              .present(path);
            }
        };

        fixture.readerOver(recording).baseline().unwrap();
        assertThat(asked).contains(HostPath.CGROUP_MEMORY_EVENTS.in(WindowFixture.DOCKER_GROUP.substring(1)).unwrap())
                  .noneMatch(path -> path.contains("//"));
    }
}
