package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.RunWindow;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.HostClock;
import org.pragmatica.temper.v2.agent.adapter.WindowAdapters;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.window.Window;
import org.pragmatica.temper.v2.agent.window.OwnSnapshot;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import static org.assertj.core.api.Assertions.assertThat;

/// S2 WP10, IK's production reads end to end (D845-893): the baseline goes into `grant.json` at grant, the end is read from it at
/// seal before the release, and the window comes from the seven-row table. Each row is a failure input here: the window the
/// seal gets is the row's value, so a path that drops a read, reads the wrong baseline or reads another unit's cgroup turns one
/// of them red. The unit twins of the table stay in `WindowTableTest` and `WindowReaderTest`.
class RunWindowTest {
    private static final TicketId ID = FakeTickets.id("700000000000");
    private static final Exit FAILED = Exit.Exited.exited(1);
    private static final Exit OOM = Exit.Oom.oom();
    private static final String JOB = "temper.slice/temper-job-700000000000.service";
    private static final String ISO = "temper.slice/temper-iso-700000000000.slice";
    private static final String ENTERED = "Thu 2026-12-03 09:00:00 UTC";
    private static final String OUT = "/out";
    private static final String COPY = OUT + "/700000000000/own-memory.events";
    private static final String GLOBAL_LINE = "Out of memory: Killed process 4242 (java) total-vm:1kB\n";

    /// A host with one run granted: the baseline is read now and sits in the ticket's `grant.json`.
    private record Run(WindowFixture host, FakeTickets tickets, RunWindow window) {
        static Run granted(Path root, boolean isolated) {
            var host = baselineHost(root, isolated);
            var tickets = FakeTickets.empty();
            var window = RunWindow.runWindow(tickets, host.reader(), BookFixture.AGENT_CG, OUT);

            tickets.file("700000000000", BookPaths.GRANT, window.grantText(1, 3, 100).unwrap());
            return new Run(host, tickets, window);
        }

        WindowKills seal(Exit exit) {
            return window.atSeal(ID, false, exit).unwrap().kills();
        }
    }

    private static WindowFixture baselineHost(Path root, boolean isolated) {
        var host = WindowFixture.under(root).vmstat(10).root("user.slice", 4, 0).root("temper.slice", 1, 1).queueLocal(2)
                                .docker(3, ENTERED, WindowFixture.DOCKER_GROUP, 5).unitCopy(OUT, "700000000000", 0, 0);

        return isolated ? host.own(ISO, 0, 0) : host;
    }

    @Test
    void theGrantTextCarriesTheBudgetTheBookSumsAndTheBaseline(@TempDir Path root) {
        var run = Run.granted(root, false);
        var text = run.tickets().find(ID, BookPaths.GRANT).unwrap().unwrap();

        var record = BookStores.grantRecord(text).unwrap();

        assertThat(BookStores.grantBudget(text).unwrap().b()).isEqualTo(100);
        assertThat(record.epoch()).isEqualTo(1);
        assertThat(record.answerSeq()).isEqualTo(3);
        assertThat(record.baseline()).isEqualTo(run.host().reader().baseline().unwrap());
    }

    @Test
    void row1ADockerRestartSinceTheGrantReadsDockerRestart(@TempDir Path root) {
        var run = Run.granted(root, false);

        run.host().docker(4, ENTERED, WindowFixture.DOCKER_GROUP, 5);

        assertThat(run.seal(FAILED)).isEqualTo(WindowKills.DOCKER_RESTART);
    }

    /// I-W2 (C-364): the global counter alone is no evidence of a host kill (it counts the job units' kills); a global kill line in the journal is.
    @Test
    void row2AGlobalKillLineReadsHostOomAndIsLostAndTheGlobalCounterAloneDoesNot(@TempDir Path root) {
        var run = Run.granted(root, false);

        run.host().vmstat(11);
        assertThat(run.seal(FAILED)).isEqualTo(WindowKills.OTHER);
        run.host().journal(GLOBAL_LINE);
        var window = run.window().atSeal(ID, false, FAILED).unwrap();

        assertThat(window.kills()).isEqualTo(WindowKills.HOST_OOM);
        assertThat(window.kills().lostReason().isPresent()).isTrue();
    }

    @Test
    void row2AKillInARootChildWithoutALimitEventReadsHostOom(@TempDir Path root) {
        var run = Run.granted(root, false);

        run.host().vmstat(12).root("user.slice", 6, 0);

        assertThat(run.seal(FAILED)).isEqualTo(WindowKills.HOST_OOM);
    }

    @Test
    void row2ARootChildWithExactlyOneMoreKillThanLimitEventsReadsHostOom(@TempDir Path root) {
        var run = Run.granted(root, false);

        run.host().vmstat(11).root("user.slice", 5, 0);

        assertThat(run.seal(FAILED)).isEqualTo(WindowKills.HOST_OOM);
    }

    @Test
    void row2ARootChildWithAsManyKillsAsLimitEventsIsItsOwnLimitAndReadsOther(@TempDir Path root) {
        var run = Run.granted(root, false);

        run.host().vmstat(11).root("user.slice", 5, 1);

        assertThat(run.seal(FAILED)).isEqualTo(WindowKills.OTHER);
    }

    @Test
    void row2ACounterReadingHostOomWithNoJournalLineStaysLost(@TempDir Path root) {
        var run = Run.granted(root, false);

        run.host().vmstat(13).root("user.slice", 7, 0).journal("");

        assertThat(run.seal(OOM)).isEqualTo(WindowKills.HOST_OOM);
        assertThat(run.seal(FAILED)).isEqualTo(WindowKills.HOST_OOM);
    }

    @Test
    void row2AJournalLineWithQuietCountersAddsHostOom(@TempDir Path root) {
        var run = Run.granted(root, false);

        run.host().journal(GLOBAL_LINE);

        assertThat(run.seal(FAILED)).isEqualTo(WindowKills.HOST_OOM);
    }

    @Test
    void row3AnOomExitWithNoKernelKillInTheUnitReadsOomd(@TempDir Path root) {
        var run = Run.granted(root, false);

        assertThat(run.seal(OOM)).isEqualTo(WindowKills.OOMD);
    }

    @Test
    void row4AKillInTheStandingDependenciesReadsStandingOom(@TempDir Path root) {
        var run = Run.granted(root, false);

        run.host().docker(3, ENTERED, WindowFixture.DOCKER_GROUP, 6);

        assertThat(run.seal(FAILED)).isEqualTo(WindowKills.STANDING_OOM);
    }

    @Test
    void row5TemperSlicesOwnLimitReadsQueueOom(@TempDir Path root) {
        var run = Run.granted(root, false);

        run.host().queueLocal(3);

        assertThat(run.seal(FAILED)).isEqualTo(WindowKills.QUEUE_OOM);
    }

    /// The same through the real reads: the unit's copy says `oom_kill 1` and `oom 0`, the slice's local file one more `oom` than the baseline.
    @Test
    void row5TheVictimOfANeighboursMemoryReadsQueueOomNeverOwn(@TempDir Path root) {
        var run = Run.granted(root, false);

        run.host().unitCopy(OUT, "700000000000", 0, 1).queueLocal(3);

        assertThat(run.seal(FAILED)).isEqualTo(WindowKills.QUEUE_OOM);
        assertThat(run.seal(OOM)).isEqualTo(WindowKills.QUEUE_OOM);
    }

    @Test
    void row6TheRunsOwnLimitReadsOwnAndAnOomExitIsItsOwnOutcome(@TempDir Path root) {
        var run = Run.granted(root, false);

        run.host().unitCopy(OUT, "700000000000", 1, 1).root("temper.slice", 2, 2);

        assertThat(run.seal(OOM)).isEqualTo(WindowKills.OWN);
    }

    @Test
    void row7AnotherLimitsKillLeavesTheRunsOwnOutcomeAndNoKillReadsNone(@TempDir Path root) {
        var run = Run.granted(root, false);

        assertThat(run.seal(FAILED)).isEqualTo(WindowKills.NONE);
        run.host().vmstat(11).root("user.slice", 5, 1);
        assertThat(run.seal(FAILED)).isEqualTo(WindowKills.OTHER);
    }

    @Test
    void aReleasedNeighboursOwnLimitKillReadsOther(@TempDir Path root) throws Exception {
        var neighbour = "user.slice/app-neighbour.scope";
        var run = Run.granted(root, false);
        run.host().own(neighbour, 0, 0);
        var seen = new ArrayList<String>();
        var sealing = RunWindow.runWindow(run.tickets(), run.host().readerOver(recording(run.host(), seen)), BookFixture.AGENT_CG, OUT);

        Files.delete(run.host().onDisk(HostPath.CGROUP_MEMORY_EVENTS.in(neighbour).unwrap()));
        run.host().vmstat(11).root("user.slice", 5, 1);
        var window = sealing.atSeal(ID, false, FAILED).unwrap();

        assertThat(window.kills()).isEqualTo(WindowKills.OTHER);
    }

    @Test
    void theSealReadsOnlyTheCountedRootChildrenTheQueueTheDockerUnitTheUnitsCopyAndTheIsoSlice(@TempDir Path root) {
        var run = Run.granted(root, true);
        var seen = new ArrayList<String>();
        var sealing = RunWindow.runWindow(run.tickets(), run.host().readerOver(recording(run.host(), seen)), BookFixture.AGENT_CG, OUT);

        sealing.atSeal(ID, true, FAILED).unwrap();

        assertThat(seen).containsExactlyInAnyOrder(HostPath.VMSTAT.path(),
                                                   events(HostPath.CGROUP_MEMORY_EVENTS, "user.slice"),
                                                   events(HostPath.CGROUP_MEMORY_EVENTS_LOCAL, "temper.slice"),
                                                   events(HostPath.CGROUP_MEMORY_EVENTS, WindowFixture.DOCKER_GROUP),
                                                   COPY,
                                                   events(HostPath.CGROUP_MEMORY_EVENTS, ISO));
        assertThat(seen).as("never a cgroup that holds a job unit: temper.slice, the docker unit's holder, the job unit's own cgroup")
                        .doesNotContain(events(HostPath.CGROUP_MEMORY_EVENTS, "temper.slice"),
                                        events(HostPath.CGROUP_MEMORY_EVENTS, WindowFixture.parentOf(WindowFixture.DOCKER_GROUP)),
                                        events(HostPath.CGROUP_MEMORY_EVENTS, JOB));
    }

    @Test
    void aPlainJobsOwnSetIsItsUnitAloneAndAnIsolatedJobsAddsItsSlice(@TempDir Path root) {
        var plain = Run.granted(root.resolve("plain"), false);
        var isolated = Run.granted(root.resolve("iso"), true);

        plain.host().unitCopy(OUT, "700000000000", 0, 0);
        isolated.host().own(ISO, 1, 1).root("temper.slice", 2, 2);

        assertThat(plain.seal(OOM)).isEqualTo(WindowKills.OOMD);
        assertThat(isolated.window().atSeal(ID, true, OOM).unwrap().kills()).isEqualTo(WindowKills.OWN);
        assertThat(isolated.window().atSeal(ID, false, OOM).unwrap().kills()).isEqualTo(WindowKills.OOMD);
        assertThat(BookFixture.AGENT_CG.isoCgroup(ID)).isEqualTo(ISO);
    }

    /// I-W1 (C-398): the seal calls the window only once the unit settled, so a copy that is not there is the named cause `OwnSnapshot.COPY_MISSING` at once, whatever the elapsed time, and never a live read of the cgroup (here present and quiet,
    /// the input on which a live read claims a window nobody snapshotted) and never zero.
    @Test
    void aCopyThatIsNotThereAfterTheEndStateIsTheNamedCauseNeverALiveReadNeverZero(@TempDir Path root) throws Exception {
        var run = Run.granted(root, false);

        run.host().own(JOB, 0, 0);
        Files.delete(run.host().onDisk(COPY));

        assertThat(failure(run.window().atSeal(ID, false, FAILED)).message()).contains(OwnSnapshot.COPY_MISSING);
    }

    @Test
    void theSnapshotIsReadOnceItIsThere(@TempDir Path root) {
        var run = Run.granted(root, false);

        assertThat(run.window().atSeal(ID, false, FAILED).isSuccess()).isTrue();
    }

    private static Cause failure(Result<Window> sealed) {
        return sealed.fold(cause -> cause, window -> Causes.cause("the seal succeeded"));
    }

    @Test
    void aSealWithoutAGrantFileHasNoBaselineAndFails(@TempDir Path root) {
        var host = baselineHost(root, false);
        var window = RunWindow.runWindow(FakeTickets.empty().bare("700000000000"), host.reader(), BookFixture.AGENT_CG, OUT);

        assertThat(window.atSeal(ID, false, FAILED).isFailure()).isTrue();
    }

    @Test
    void aGrantFileWithoutABaselineFailsNeverReadsAsAZeroBaseline(@TempDir Path root) {
        var host = baselineHost(root, false);
        var window = RunWindow.runWindow(FakeTickets.empty().granted("700000000000", 100), host.reader(), BookFixture.AGENT_CG, OUT);

        assertThat(window.atSeal(ID, false, FAILED).isFailure()).isTrue();
    }

    @Test
    void theProductionReaderReadsTheHostUnderItsRoot(@TempDir Path root) {
        baselineHost(root, false);
        CommandRunner systemctl = argv -> org.pragmatica.lang.Result.success(CommandOutput.commandOutput(0,
                                                                                                         argv.getFirst().equals("systemctl") && argv.contains("--property=NRestarts")
                                                                                                         ? "3\n"
                                                                                                         : "\n"));

        var baseline = WindowAdapters.reader(root, systemctl, Clock.fixed(WindowFixture.START, ZoneOffset.UTC)).baseline().unwrap();

        assertThat(baseline.vmstat()).isEqualTo(10);
        assertThat(baseline.roots().counters()).containsOnlyKeys("user.slice");
        assertThat(baseline.docker().restarts()).isEqualTo(3);
    }

    private static boolean grantFails(WindowFixture host) {
        return RunWindow.runWindow(FakeTickets.empty(), host.reader(), BookFixture.AGENT_CG, OUT).grantText(1, 3, 100).isFailure();
    }

    @Test
    void aGrantFailsWhenTheVmstatBaselineCannotBeRead(@TempDir Path root) {
        var unreadable = WindowFixture.under(root).root("user.slice", 4, 0).queueLocal(2)
                                      .docker(3, ENTERED, WindowFixture.DOCKER_GROUP, 5);

        assertThat(grantFails(unreadable)).isTrue();
        assertThat(grantFails(unreadable.vmstat(10))).isFalse();
    }

    @Test
    void aGrantFailsWhenTheDockerBaselineCannotBeRead(@TempDir Path root) {
        var unreadable = baselineHost(root, false).showFails(1, "Failed to connect to bus");

        assertThat(grantFails(unreadable)).isTrue();
    }

    @Test
    void theProductionRunWindowReadsTheHostFromTheRootAndTheSystemClock() {
        var reader = RunWindow.runWindow(FakeTickets.empty(), WindowAdapters.reader(java.nio.file.Path.of("/"), HostAdapters.boundedRunner(java.time.Duration.ofSeconds(30)), HostClock.system()), BookFixture.AGENT_CG, OUT).reader();

        assertThat(reader.files().present("/etc/hosts").unwrap()).isTrue();
        assertThat(Duration.between(reader.clock().instant(), Instant.now()).abs()).isLessThan(Duration.ofMinutes(1));
        assertThat(reader.clock().getZone()).isEqualTo(ZoneOffset.UTC);
    }

    private static String events(HostPath entry, String cgroup) {
        return entry.in(cgroup).unwrap();
    }

    private static org.pragmatica.temper.v2.agent.seam.HostFiles recording(WindowFixture host, List<String> seen) {
        return new org.pragmatica.temper.v2.agent.seam.HostFiles() {
            @Override
            public org.pragmatica.lang.Result<org.pragmatica.lang.Option<String>> find(String path) {
                seen.add(path);
                return host.files().find(path);
            }

            @Override
            public org.pragmatica.lang.Result<Boolean> present(String path) {
                seen.add(path);
                return host.files().present(path);
            }
        };
    }
}
