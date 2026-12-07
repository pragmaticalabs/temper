package org.pragmatica.temper.v2.agent.mutate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.mutate.MutantBuild.BuildEnd;
import org.pragmatica.temper.v2.agent.mutate.adapter.CgroupBuild;
import org.pragmatica.temper.v2.agent.mutate.adapter.SurefireReports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

/// C-V242-R1 items 1, 2 and 4 over the kernel model: the watch is a loop (constant stack), the unit's sub-cgroup is killed once on
/// EVERY exit path after the start, and a verdict reads only the reports its own build wrote.
class CgroupBuildTest {
    private static final long GIB = 1L << 30;
    private static final String CPU = "usage_usec 5\n";
    private static final String OOM = "oom 0\noom_kill 0\n";
    private static final String KILL = "write m-m1/cgroup.kill=1";
    private static final String GOOD = "<testsuite><testcase classname=\"org.x.ATest\" name=\"ok\"/></testsuite>";
    private static final String TORN = "<testsuite><testcase classname=\"org.x.ATest\" name=\"ok\"/";
    private static final String STALE = "<testsuite><testcase classname=\"org.x.StaleTest\" name=\"old\"><failure message=\"m\"/></testcase></testsuite>";

    @TempDir
    Path workspace;

    private final RecordingCgroupFs fs = new RecordingCgroupFs().process(77, "", -800);
    private boolean killRefused;
    private final CgroupFs refusingKill = new CgroupFs() {
        @Override
        public Result<Unit> create(String cgroup) {
            return fs.create(cgroup);
        }

        @Override
        public Result<Unit> write(String cgroup, String file, String text) {
            return killRefused && "cgroup.kill".equals(file)
                   ? Causes.cause("kill refused").result()
                   : fs.write(cgroup, file, text);
        }

        @Override
        public Result<Option<String>> find(String cgroup, String file) {
            return fs.find(cgroup, file);
        }

        @Override
        public Result<Unit> writeProc(long pid, String file, String text) {
            return fs.writeProc(pid, file, text);
        }
    };
    private final CgroupTree tree = CgroupTree.cgroupTree(refusingKill, 8 * GIB, GIB / 2).unwrap();
    private final Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);

    /// A build that ends after `endsAfter` polls; `atPoll` runs on each poll with its number.
    private static final class Process implements Held {
        private final long pid;
        private final int endsAfter;
        private final IntConsumer atPoll;
        int polls;

        Process(long pid, int endsAfter, IntConsumer atPoll) {
            this.pid = pid;
            this.endsAfter = endsAfter;
            this.atPoll = atPoll;
        }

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
            polls++;
            atPoll.accept(polls);
            return polls > endsAfter
                   ? Option.some(0)
                   : Option.none();
        }
    }

    private int launched;
    private boolean joined;

    /// A launcher that seeds the build's own counters (the cgroup exists only once `open` ran) and runs `build` at the launch.
    private Launcher launcher(String mid, int endsAfter, IntConsumer atPoll, Runnable build) {
        return _ -> {
            launched++;
            fs.file("m-" + mid, "cpu.stat", CPU);
            fs.file("m-" + mid, "memory.events.local", OOM);
            build.run();
            return Result.success(new Process(fs.fork(77), endsAfter, atPoll));
        };
    }

    private Launcher plain(int endsAfter, IntConsumer atPoll) {
        return launcher("m1", endsAfter, atPoll, () -> {});
    }

    /// A reports fake whose clear always works and whose collect answers `collected`.
    private static Reports reports(Result<OwnRun> collected) {
        return new Reports() {
            @Override
            public Result<Unit> clear() {
                return Result.unitResult();
            }

            @Override
            public Result<OwnRun> collect(int exitCode) {
                return collected;
            }
        };
    }

    private static Reports clean() {
        return reports(Result.success(OwnRun.ownRun(0, Map.of(), List.of(), false)));
    }

    private Result<BuildEnd> build(Launcher launcher, Reports reports, String mid, Option<Bound> bound) {
        if (!joined) {
            tree.joinDriver(77).unwrap();
            joined = true;
        }
        fs.log.clear();
        return attempt(() -> CgroupBuild.cgroupBuild(tree, launcher, reports, clock, _ -> Result.unitResult())
                                        .build(mid, List.of("mvn"), bound));
    }

    /// A build that throws is an assertion failure here, so a red names what it threw.
    private static Result<BuildEnd> attempt(Supplier<Result<BuildEnd>> build) {
        try {
            return build.get();
        } catch (Throwable thrown) {
            throw new AssertionError("build() threw " + thrown, thrown);
        }
    }

    private long kills() {
        return fs.log.stream().filter(KILL::equals).count();
    }

    private static Option<Bound> bound() {
        return Option.some(Bound.bound(100_000_000L, 1_000_000L).unwrap());
    }

    // ---- item 1: the watch is a loop

    @Test
    void aWatchOfOneHundredThousandPolls_withANoOpPause_returnsNormally() {
        var ended = build(plain(100_000, _ -> {}), clean(), "m1", Option.none());

        assertThat(ended.isSuccess()).as("a 100000-poll watch ends with the build's exit").isTrue();
        assertThat(kills()).isEqualTo(1);
    }

    // ---- item 2: the final kill is owned by the build boundary

    @Test
    void aCpuReadThatFailsMidWatch_stillKillsTheSubCgroupOnce() {
        var launcher = plain(10, poll -> {
            if (poll == 3) {
                fs.unreadable("m-m1", "cpu.stat");
            }
        });

        var ended = build(launcher, clean(), "m1", bound());

        assertThat(ended.isFailure()).isTrue();
        assertThat(kills()).as("kills of m-m1 after a cpu read failure").isEqualTo(1);
    }

    @Test
    void aReportsCollectThatFails_stillKillsTheSubCgroupOnce() {
        var ended = build(plain(2, _ -> {}), reports(Causes.cause("reports unreadable").result()), "m1", Option.none());

        assertThat(ended.isFailure()).isTrue();
        assertThat(kills()).as("kills of m-m1 after reports.collect failed").isEqualTo(1);
    }

    @Test
    void anOomReadThatFails_stillKillsTheSubCgroupOnce() {
        var ended = build(plain(2, poll -> {
            if (poll == 2) {
                fs.unreadable("m-m1", "memory.events.local");
            }
        }), clean(), "m1", Option.none());

        assertThat(ended.isFailure()).isTrue();
        assertThat(kills()).as("kills of m-m1 after the oom read failed").isEqualTo(1);
    }

    @Test
    void aWatchThatThrows_isAFailure_andStillKillsTheSubCgroupOnce() {
        var ended = build(plain(5, poll -> {
            if (poll == 2) {
                throw new IllegalStateException("the held build broke");
            }
        }), clean(), "m1", Option.none());

        assertThat(ended.isFailure()).isTrue();
        assertThat(kills()).as("kills of m-m1 after the watch threw").isEqualTo(1);
    }

    @Test
    void aKillThatFailsAfterARunThatSucceeded_isTheFailure_sinceADaemonMayStillRun() {
        killRefused = true;

        var ended = build(plain(2, _ -> {}), clean(), "m1", Option.none());

        assertThat(ended.isFailure()).isTrue();
        ended.onFailure(cause -> assertThat(cause.message()).contains("kill refused"));
    }

    @Test
    void aKillThatFailsAfterARunThatFailed_isAbsorbed_theRunsOwnCauseIsReturned() {
        killRefused = true;

        var ended = build(plain(2, _ -> {}), reports(Causes.cause("reports unreadable").result()), "m1", Option.none());

        assertThat(ended.isFailure()).isTrue();
        ended.onFailure(cause -> assertThat(cause.message()).as("the run's cause (Result.all aggregates it as a Composite), not the kill's").contains("reports unreadable").doesNotContain("kill refused"));
    }

    @Test
    void aBuildThatEndsNormally_killsTheSubCgroupOnceAfterReadingItsCounters() {
        var ended = build(plain(2, _ -> {}), clean(), "m1", Option.none());

        assertThat(ended.isSuccess()).isTrue();
        assertThat(kills()).isEqualTo(1);
        assertThat(fs.log.indexOf(KILL)).isEqualTo(fs.log.size() - 1);
    }

    // ---- item 4: a verdict reads only its own build's reports

    private void report(String name, String xml) {
        try {
            var dir = Files.createDirectories(workspace.resolve("mod/target/surefire-reports"));

            Files.writeString(dir.resolve(name), xml);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private Result<BuildEnd> reportingBuild(String mid, String name, String xml) {
        return build(launcher(mid, 1, _ -> {}, () -> report(name, xml)),
                     SurefireReports.surefireReports(workspace),
                     mid,
                     Option.none());
    }

    @Test
    void aTornReportLeftByOneBuild_makesThatBuildAnError_andNotTheNextBuilds() {
        var torn = reportingBuild("m1", "TEST-org.x.TornTest.xml", TORN);

        assertThat(torn.isFailure()).as("the build that wrote the torn report").isTrue();

        var next = reportingBuild("m2", "TEST-org.x.ATest.xml", GOOD);

        assertThat(next.isSuccess()).as("the next build, whose own report is whole").isTrue();
        assertThat(next.unwrap().run().testcasesByClass()).containsExactly(Map.entry("org.x.ATest", 1));
    }

    @Test
    void aReportLeftBeforeTheLaunch_isNotThisBuildsEvidence() {
        report("TEST-org.x.StaleTest.xml", STALE);

        var ended = reportingBuild("m1", "TEST-org.x.ATest.xml", GOOD);

        assertThat(ended.isSuccess()).isTrue();
        assertThat(ended.unwrap().run().failures()).as("failures of the stale report").isEmpty();
        assertThat(ended.unwrap().run().testcasesByClass()).containsExactly(Map.entry("org.x.ATest", 1));
    }

    @Test
    void aClearThatFails_refusesTheLaunch_andNothingIsOpenedOrKilled() {
        var refusing = new Reports() {
            @Override
            public Result<Unit> clear() {
                return Causes.cause("a report remains").result();
            }

            @Override
            public Result<OwnRun> collect(int exitCode) {
                return clean().collect(exitCode);
            }
        };

        var ended = build(plain(1, _ -> {}), refusing, "m1", Option.none());

        assertThat(ended.isFailure()).isTrue();
        assertThat(launched).isZero();
        assertThat(fs.log).as("nothing was opened, started or killed").isEmpty();
    }

    @Test
    void aLeftoverReportThatCannotBeRemoved_refusesTheLaunch() throws Exception {
        report("TEST-org.x.StaleTest.xml", STALE);
        var dir = workspace.resolve("mod/target/surefire-reports");

        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            assumeThat(Files.isWritable(dir)).as("the directory is read-only for this user").isFalse();
            var ended = reportingBuild("m1", "TEST-org.x.ATest.xml", GOOD);

            assertThat(ended.isFailure()).isTrue();
            assertThat(launched).as("launches with a leftover report that cannot be removed").isZero();
        } finally {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }
}
