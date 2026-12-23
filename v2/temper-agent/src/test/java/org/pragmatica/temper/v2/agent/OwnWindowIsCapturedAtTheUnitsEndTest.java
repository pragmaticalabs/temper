package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.RunWindow;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.window.JobMemory;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.UnitFixture.GIB;
import static org.pragmatica.temper.v2.agent.UnitFixture.SCRIPT;
import static org.pragmatica.temper.v2.agent.UnitFixture.UID;

/// #354: systemd removes a job unit's cgroup, and its `memory.events` with it, once the unit ended, so the seal that read the file always lost the race and the window was `unreadable` (an OOM on the job's own budget then
/// sealed `LOST(host-oom)`). The unit now copies its own `memory.events` at its end (`ExecStopPost`, while the cgroup is still there) and the seal reads the copy. These tests pin both halves: the vector asks for the copy, and the
/// seal of a run whose cgroup is gone reads it, for an own-budget OOM as the run's own and for a real host OOM still as the host's.
class OwnWindowIsCapturedAtTheUnitsEndTest {
    private static final String ID_TEXT = "700000000000";
    private static final TicketId ID = FakeTickets.id(ID_TEXT);
    private static final String JOB = "temper.slice/temper-job-" + ID_TEXT + ".service";
    private static final String ENTERED = "Thu 2026-12-03 09:00:00 UTC";
    private static final String HOLDER = "temper.slice/user@1001.service/app.slice";
    private static final String COPY_NONE = "low 0\nhigh 0\nmax 0\noom 0\noom_kill 0\noom_group_kill 0\n";
    private static final String COPY_OWN_OOM = "low 0\nhigh 0\nmax 4\noom 1\noom_kill 1\noom_group_kill 0\n";

    // ---- the vector asks the unit for the copy

    private static List<String> properties(List<String> argv) {
        var found = new ArrayList<String>();

        for (var index = 0; index < argv.size() - 1; index++) {
            if (argv.get(index).equals("-p")) {
                found.add(argv.get(index + 1));
            }
        }
        return found;
    }

    private static List<String> started(UnitArgv argv, UnitFixture.Shape shape) {
        return UnitFixture.vector(argv, UnitFixture.offer(shape, 2 * GIB)).unwrap();
    }

    private static UnitArgv capturing() {
        return UnitArgv.unitArgv(UID, SCRIPT).unwrap()
                       .withLayout(UnitArgv.Layout.layout("/s/ws", "/s/mirror", "/s/out", "/s/jobs").capturingWindowIn(HOLDER));
    }

    @Test
    void everyUnitCopiesItsOwnMemoryEventsAtItsEndWhileItsCgroupIsStillThere() {
        for (var shape : UnitFixture.shapes()) {
            assertThat(properties(started(capturing(), shape))).as(shape.toString())
                .contains("ExecStopPost=-/bin/cp -n /sys/fs/cgroup/" + HOLDER + "/temper-job-t00000000001.service/memory.events /s/out/t00000000001/" + UnitArgv.OWN_EVENTS);
        }
    }

    @Test
    void aFailedCopyIsInvisibleToTheUnitsResultBecauseTheCommandIsPrefixedWithADash() {
        var stop = properties(started(capturing(), UnitFixture.shapes().getFirst())).stream().filter(property -> property.startsWith("ExecStopPost=")).toList();

        assertThat(stop).hasSize(3);
        assertThat(stop).allSatisfy(property -> assertThat(property).startsWith("ExecStopPost=-/bin/cp -n "));
    }

    /// #470: the unit also copies its `memory.peak` and `memory.stat`, each by a step of its own so that a failed copy of one leaves the others.
    @Test
    void everyUnitAlsoCopiesItsMemoryPeakAndMemoryStatAtItsEnd() {
        for (var shape : UnitFixture.shapes()) {
            assertThat(properties(started(capturing(), shape))).as(shape.toString())
                .contains("ExecStopPost=-/bin/cp -n /sys/fs/cgroup/" + HOLDER + "/temper-job-t00000000001.service/memory.peak /s/out/t00000000001/" + UnitArgv.OWN_PEAK,
                          "ExecStopPost=-/bin/cp -n /sys/fs/cgroup/" + HOLDER + "/temper-job-t00000000001.service/memory.stat /s/out/t00000000001/" + UnitArgv.OWN_STAT);
        }
    }

    /// #577: a unit that exited 0 is `exited` and its cgroup removed before `ExecStopPost` runs, which then sees a new empty one: `-n` keeps what the
    /// job itself copied as its last act (`job.sh`, the mutate driver), so the step only covers a run killed before that act.
    @Test
    void theEndCopyKeepsWhatTheJobAlreadyCopied() {
        var stop = properties(started(capturing(), UnitFixture.shapes().getFirst())).stream().filter(property -> property.startsWith("ExecStopPost=")).toList();

        assertThat(stop).hasSize(3);
        assertThat(stop).allSatisfy(property -> assertThat(property).startsWith("ExecStopPost=-/bin/cp -n "));
    }

    @Test
    void aLayoutThatDoesNotCaptureAsksForNoCopy() {
        var plain = UnitArgv.unitArgv(UID, SCRIPT).unwrap().withLayout(UnitArgv.Layout.layout("/s/ws", "/s/mirror", "/s/out", "/s/jobs"));

        assertThat(properties(started(plain, UnitFixture.shapes().getFirst())).stream().filter(property -> property.startsWith("ExecStopPost"))).isEmpty();
    }

    @Test
    void aPathSystemdWouldParseInsteadOfPassingIsNotCaptured() {
        var spaced = UnitArgv.unitArgv(UID, SCRIPT).unwrap().withLayout(UnitArgv.Layout.layout("/s/ws", "/s/mirror", "/s/my out", "/s/jobs").capturingWindowIn(HOLDER));

        assertThat(properties(started(spaced, UnitFixture.shapes().getFirst())).stream().filter(property -> property.startsWith("ExecStopPost"))).isEmpty();
    }

    // ---- the seal reads the copy

    private record Run(WindowFixture host, RunWindow window, String out) {
        static Run granted(Path root) {
            var host = WindowFixture.under(root.resolve("host")).vmstat(10).root("user.slice", 4, 0).root("temper.slice", 1, 1).queueLocal(2)
                                    .docker(3, ENTERED, WindowFixture.DOCKER_GROUP, 5).own(JOB, 0, 0);
            var tickets = FakeTickets.empty();
            var out = "/out";
            var window = RunWindow.runWindow(tickets, host.reader(), BookFixture.AGENT_CG, out);

            tickets.file(ID_TEXT, BookPaths.GRANT, window.grantText(1, 3, 100).unwrap());
            return new Run(host, window, out);
        }

        /// What the unit's `ExecStopPost` left, and the unit's cgroup gone as systemd removes it.
        Run unitEnded(String copy) throws IOException {
            host.unitCopyText(out, ID_TEXT, copy);
            host.ownGone(JOB);
            return this;
        }

        WindowKills seal(Exit exit) {
            return window.atSeal(ID, false, exit).unwrap().kills();
        }
    }

    @Test
    void theWindowIsReadableAtSealOfAUnitWhoseCgroupIsGone(@TempDir Path root) throws IOException {
        var run = Run.granted(root).unitEnded(COPY_NONE);

        assertThat(run.window().atSeal(ID, false, Exit.Exited.exited(1)).isSuccess()).isTrue();
        assertThat(run.seal(Exit.Exited.exited(0))).isEqualTo(WindowKills.NONE);
    }

    /// #470: the seal's read of the unit's end figures is from the copies in `<out>/<id>`, with the unit's cgroup already gone.
    @Test
    void thePeakAndAnonAreReadAtSealFromTheUnitsCopiesWhenItsCgroupIsGone(@TempDir Path root) throws IOException {
        var run = Run.granted(root).unitEnded(COPY_NONE);

        run.host().unitMemory(run.out(), ID_TEXT, "3000000000\n", "anon 1200000000\nfile 1800000000\nactive_file 1\ninactive_file 1\nfile_dirty 0\nfile_writeback 0\nslab_reclaimable 1\n");

        var memory = run.window().memoryAtSeal(ID);

        assertThat(memory.peakBytes()).isEqualTo(Option.some(3_000_000_000L));
        assertThat(memory.anonEndBytes()).isEqualTo(Option.some(1_200_000_000L));
    }

    @Test
    void noCopiesLeftByTheUnit_areNoFiguresAtSeal(@TempDir Path root) throws IOException {
        var run = Run.granted(root).unitEnded(COPY_NONE);

        var memory = run.window().memoryAtSeal(ID);

        assertThat(memory).isEqualTo(JobMemory.jobMemory(Option.none(), Option.none(), Option.none(), Option.none(), Option.some(0L)));
    }

    @Test
    void anOwnBudgetOomSealsAsTheRunsOwnOomAndNotAsAHostOomWhenItsCgroupIsGone(@TempDir Path root) throws IOException {
        var run = Run.granted(root).unitEnded(COPY_OWN_OOM);

        run.host().root("temper.slice", 2, 2);

        var window = run.window().atSeal(ID, false, Exit.Oom.oom()).unwrap();

        assertThat(window.kills()).isEqualTo(WindowKills.OWN);
        assertThat(window.kills().lostReason().isPresent()).isFalse();
    }

    @Test
    void aRealHostOomStillSealsHostOomWhenTheUnitsCopyShowsNoKillOfItsOwn(@TempDir Path root) throws IOException {
        var run = Run.granted(root).unitEnded(COPY_NONE);

        run.host().vmstat(11).root("user.slice", 5, 0);

        assertThat(run.seal(Exit.Oom.oom())).isEqualTo(WindowKills.HOST_OOM);
    }

    /// The host-oom row outranks the own row in the window table, so the test above holds whatever the copy says; this one is the copy's own negative: an `oom` exit whose copy shows no kill in the unit is
    /// not the run's own limit (it reads `oomd`, a loss), so a copy that always claimed an own kill turns it red.
    @Test
    void anOomExitWhoseCopyShowsNoKillInTheUnitIsNeverTheRunsOwnOom(@TempDir Path root) throws IOException {
        var run = Run.granted(root).unitEnded(COPY_NONE);

        assertThat(run.seal(Exit.Oom.oom())).isEqualTo(WindowKills.OOMD);
    }

    @Test
    void theCopyIsWhatTheSealReadsNotTheCgroupTheHostStillShows(@TempDir Path root) throws IOException {
        var run = Run.granted(root);

        run.host().own(JOB, 0, 0).root("temper.slice", 2, 2);
        run.host().unitCopyText(run.out(), ID_TEXT, COPY_OWN_OOM);

        assertThat(run.seal(Exit.Oom.oom())).isEqualTo(WindowKills.OWN);
    }

    /// I-W1: no copy is never a live read of the cgroup (here present and quiet): past the bound it is a failure, and so it is with the cgroup gone.
    @Test
    void aUnitWithNoCopyIsNeverReadLiveWhetherItsCgroupIsThereOrGone(@TempDir Path root) {
        var run = Run.granted(root);

        assertThat(run.window().atSeal(ID, false, Exit.Exited.exited(1)).isFailure()).isTrue();
        run.host().ownGone(JOB);
        assertThat(run.window().atSeal(ID, false, Exit.Exited.exited(1)).isFailure()).isTrue();
    }

    @Test
    void aCopyThatFitsNoMemoryEventsGrammarFailsNeverReadsZero(@TempDir Path root) throws IOException {
        var run = Run.granted(root).unitEnded("oom_kill many\n");

        assertThat(run.window().atSeal(ID, false, Exit.Oom.oom()).isFailure()).isTrue();
    }
}
