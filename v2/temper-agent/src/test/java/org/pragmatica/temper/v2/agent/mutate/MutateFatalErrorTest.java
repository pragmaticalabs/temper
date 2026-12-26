package org.pragmatica.temper.v2.agent.mutate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.mutate.Edits.Original;
import org.pragmatica.temper.v2.agent.mutate.adapter.CgroupBuild;
import org.pragmatica.temper.v2.agent.mutate.adapter.DiskRowSink;
import org.pragmatica.temper.v2.agent.mutate.adapter.LogNotes;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.spec.MutantDef;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.mutate.MutateDriverFixtures.mutant;

/// #622: an `Error` while a mutant is run or its reports are read (the driver over the real `CgroupBuild`): the log names it, that
/// mutant and every later one read `NOT-RUN`, the rows sealed before stay, and the run ends incomplete.
class MutateFatalErrorTest {
    private static final long GIB = 1L << 30;
    private static final List<String> MIDS = List.of("control", "m1", "m2", "m3");

    @TempDir
    Path out;

    private final RecordingCgroupFs fs = new RecordingCgroupFs().process(77, "", -800);
    private final AtomicLong millis = new AtomicLong();
    private int launched;
    private int collected;

    private Clock ticking() {
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return Instant.ofEpochMilli(millis.incrementAndGet());
            }
        };
    }

    private Launcher launcher() {
        return _ -> {
            var mid = MIDS.get(launched++);
            var pid = fs.fork(77);

            fs.file("m-" + mid, "cpu.stat", "usage_usec 5\n");
            fs.file("m-" + mid, "memory.events.local", "oom 0\noom_kill 0\n");
            return Result.success(new Held() {
                @Override
                public long pid() {
                    return pid;
                }

                @Override
                public Result<Unit> release() {
                    return Result.unitResult();
                }

                @Override
                public Result<Unit> abort() {
                    return Result.unitResult();
                }

                @Override
                public Option<Integer> exitCode() {
                    return Option.some(0);
                }
            });
        };
    }

    /// Green reports, except that the `failing`-th read (1 is the control's) throws `error`.
    private Reports reports(int failing, Error error) {
        return new Reports() {
            @Override
            public Result<Unit> clear() {
                return Result.unitResult();
            }

            @Override
            public Result<OwnRun> collect(int exitCode) {
                if (++collected == failing) {
                    throw error;
                }

                return Result.success(OwnRun.ownRun(0, Map.of("org.x.ATest", 1), List.of(), false));
            }
        };
    }

    private static Edits edits() {
        return new Edits() {
            @Override
            public Result<Original> apply(MutantDef definition) {
                return Result.success(Original.original(definition.file(), "a", "sha"));
            }

            @Override
            public Result<Unit> restore(Original original) {
                return Result.unitResult();
            }
        };
    }

    private MutateEnd run(int failing, Error error) {
        var tree = CgroupTree.cgroupTree(fs, 8 * GIB, GIB / 2).unwrap();

        tree.joinDriver(77).unwrap();
        var builds = CgroupBuild.cgroupBuild(tree, launcher(), reports(failing, error), ticking(), _ -> Result.unitResult());
        var driver = MutateDriver.mutateDriver(edits(),
                                               builds,
                                               DiskRowSink.diskRowSink(out.resolve("rows")),
                                               LogNotes.logNotes(out.resolve("mutate.log")));
        var job = MutateJob.mutateJob(List.of(mutant("m1"), mutant("m2"), mutant("m3")), List.of("mvn"), ".").unwrap();

        return driver.run(job).unwrap();
    }

    private void expect(MutateEnd end, MutantOutcome m1, MutantOutcome m2, MutantOutcome m3, String error) throws Exception {
        var block = DiskRowSink.read(out.resolve("rows")).unwrap();

        assertThat(block.rows().keySet()).containsExactlyInAnyOrder("m1", "m2", "m3");
        assertThat(List.of(block.outcomeOf("m1"), block.outcomeOf("m2"), block.outcomeOf("m3"))).containsExactly(m1, m2, m3);
        assertThat(end.exitCode()).isEqualTo(ExitCodes.exitCode(WaitOutcome.INCOMPLETE));
        assertThat(Files.readString(out.resolve("mutate.log"))).contains(error);
    }

    @Test
    void anErrorReadingTheSecondOfThree_leavesItAndTheNextNotRun_andKillsItsBuild() throws Exception {
        var end = run(3, new OutOfMemoryError("Java heap space"));

        expect(end, MutantOutcome.SURVIVED, MutantOutcome.NOT_RUN, MutantOutcome.NOT_RUN, "java.lang.OutOfMemoryError: Java heap space");
        assertThat(fs.log).contains("write m-m2/cgroup.kill=1");
        assertThat(launched).isEqualTo(3);
    }

    @Test
    void anErrorInTheControl_leavesEveryMutantNotRun_andBuildsNone() throws Exception {
        var end = run(1, new OutOfMemoryError("Java heap space"));

        expect(end, MutantOutcome.NOT_RUN, MutantOutcome.NOT_RUN, MutantOutcome.NOT_RUN, "java.lang.OutOfMemoryError: Java heap space");
        assertThat(launched).isEqualTo(1);
    }

    @Test
    void anErrorAtTheLastMutant_leavesItNotRun_andTheEarlierRowsStand() throws Exception {
        var end = run(4, new StackOverflowError());

        expect(end, MutantOutcome.SURVIVED, MutantOutcome.SURVIVED, MutantOutcome.NOT_RUN, "java.lang.StackOverflowError");
    }

    @Test
    void anErrorThatIsNotTheVirtualMachines_stopsTheRunToo() throws Exception {
        var end = run(3, new AssertionError("broken reader"));

        expect(end, MutantOutcome.SURVIVED, MutantOutcome.NOT_RUN, MutantOutcome.NOT_RUN, "java.lang.AssertionError: broken reader");
        assertThat(launched).isEqualTo(3);
    }
}
