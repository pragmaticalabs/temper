package org.pragmatica.temper.v2.agent.source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// temper#596: a job that writes nothing, uses no CPU and changes no file is ended by job.sh itself (exit 10) with its process list and stacks in `<out>/no-output`; any one sign of life keeps it.
/// Real processes through the real script, with the watcher's numbers made small; the unit's cgroup is a directory of the test, so `cpu.stat` says what the test writes.
class JobShNoOutputTest {
    private static final int NO_OUTPUT_RC = 10;
    private static final Duration LIMIT = Duration.ofSeconds(90);
    private static final String LIVES_10_S = "for i in 1 2 3 4 5 6 7 8 9 10; do %s; sleep 1; done\n";

    @TempDir
    Path root;
    private JobFixture fx;
    private Path cgroup;
    private Map<String, String> env;

    @BeforeEach
    void unit() throws IOException {
        fx = new JobFixture(root, Map.of("silent.sh", "echo $$ > \"$CHILD_PID\"\nsleep 300\n", "ten.sh", "exit 10\n")).mirrored();
        cgroup = Files.createDirectories(root.resolve("cg/unit"));
        Files.writeString(root.resolve("proc-cgroup"), "0::/unit\n");
        Files.writeString(cgroup.resolve("cpu.stat"), "usage_usec 1000\nuser_usec 500\n");
        env = new HashMap<>(Map.of("TEMPER_PROC_CGROUP", root.resolve("proc-cgroup").toString(),
                                   "TEMPER_CGROUP_ROOT", root.resolve("cg").toString(),
                                   "TEMPER_QUIET_EVERY", "1",
                                   "TEMPER_QUIET_FOR", "3",
                                   "TEMPER_QUIET_CPU", "1",
                                   "CHILD_PID", root.resolve("child").toString()));
    }

    private void maven(String body) throws IOException {
        JobFixture.write(fx.bin.resolve("mvn"), "#!/usr/bin/env bash\necho $$ > \"$CHILD_PID\"\n" + body);
        fx.bin.resolve("mvn").toFile().setExecutable(true);
    }

    private JobFixture.Done run(String... extra) throws Exception {
        assertThat(fx.phaseWithin(LIMIT, "prepare", fx.sha, env, "--", "verify").exit()).isZero();

        return fx.phaseWithin(LIMIT, "run", fx.sha, env, extra);
    }

    private void assertEnded(JobFixture.Done done) throws Exception {
        assertThat(done.exit()).as(done.output()).isEqualTo(NO_OUTPUT_RC);
        assertThat(fx.file("no-output")).contains("sleep");
        assertThat(fx.out.resolve("no-output.part")).doesNotExist();
        assertChildGone();
        assertNoWatcherLeft();
    }

    private void assertChildGone() throws IOException {
        var pid = Long.parseLong(Files.readString(root.resolve("child")).trim());

        assertThat(ProcessHandle.of(pid).filter(ProcessHandle::isAlive)).as("the job's process " + pid).isEmpty();
    }

    private void assertKept(JobFixture.Done done) throws Exception {
        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.out.resolve("no-output")).doesNotExist();
        assertThat(fx.out.resolve("no-output.part")).doesNotExist();
        assertNoWatcherLeft();
    }

    /// The watcher is a copy of the script's process, so its command line names this test's out directory.
    private void assertNoWatcherLeft() throws Exception {
        var ps = new ProcessBuilder("ps", "-A", "-ww", "-o", "args=").redirectErrorStream(true).start();
        var lines = new String(ps.getInputStream().readAllBytes()).lines().filter(line -> line.contains(fx.out.toString())).toList();

        assertThat(ps.waitFor(10, TimeUnit.SECONDS)).isTrue();
        assertThat(lines).isEmpty();
    }

    @Test
    void aSilentRunIsEnded_andNothingRunsAfterIt() throws Exception {
        maven("sleep 300\n");
        assertEnded(run("--runs", "2", "--", "verify"));
        assertThat(fx.out.resolve("runs/2")).doesNotExist();
        assertThat(fx.out.resolve("tree-changed")).doesNotExist();
    }

    @Test
    void aSilentBootstrapIsEnded() throws Exception {
        maven("sleep 300\n");
        assertEnded(run("--bootstrap", "a", "--", "verify"));
        assertThat(fx.out.resolve("bootstrap-exit")).doesNotExist();
    }

    @Test
    void aProcessThatIgnoresTheFirstSignalIsEndedToo() throws Exception {
        maven("trap '' TERM\nsleep 300\nsleep 300\n");
        assertEnded(run("--", "verify"));
    }

    @Test
    void aSilentJavaProcessLeavesItsStack() throws Exception {
        JobFixture.write(root.resolve("Sleeper.java"),
                         "class Sleeper { public static void main(String[] a) throws Exception { stuckHere(); } static void stuckHere() throws Exception { Thread.sleep(300_000); } }\n");
        env.put("TEMPER_QUIET_FOR", "8");
        maven("java '" + root.resolve("Sleeper.java") + "' &\nsleep 300\n");
        assertEnded(run("--", "verify"));
        assertThat(fx.file("no-output")).contains("stuckHere");
        assertThat(Files.size(fx.out.resolve("no-output"))).isLessThanOrEqualTo(256 * 1024);
    }

    @Test
    void theListHoldsNoCommandLine() throws Exception {
        maven("bash -c 'sleep 300; : tops3cret'\n");
        assertEnded(run("--", "verify"));
        assertThat(fx.file("no-output")).doesNotContain("tops3cret");
    }

    @Test
    void aSilentRunThatUsesCpuIsKept() throws Exception {
        maven("n=1000\n" + LIVES_10_S.formatted("n=$((n + 700000)); echo \"usage_usec $n\" > '" + cgroup.resolve("cpu.stat") + "'"));
        assertKept(run("--", "verify"));
    }

    @Test
    void aRunThatWritesALineNowAndThenIsKept() throws Exception {
        maven(LIVES_10_S.formatted("[ $((i % 2)) = 0 ] || echo line"));
        assertKept(run("--", "verify"));
    }

    @Test
    void aRunThatOnlyWritesFilesInTheWorkspaceIsKept() throws Exception {
        maven("mkdir -p target\n" + LIVES_10_S.formatted("echo x > target/f$i"));
        assertKept(run("--", "verify"));
    }

    @Test
    void anUnreadableCpuFigureEndsNothing() throws Exception {
        Files.delete(cgroup.resolve("cpu.stat"));
        maven(LIVES_10_S.formatted(":"));
        assertKept(run("--", "verify"));
    }

    @Test
    void aShortRunIsAsBefore() throws Exception {
        env.put("TEMPER_QUIET_EVERY", "30");
        var started = System.nanoTime();

        assertKept(run("--", "verify"));
        assertThat(Duration.ofNanos(System.nanoTime() - started)).as("the end does not wait for the watcher").isLessThan(Duration.ofSeconds(25));
    }

    @Test
    void aSilentScriptIsEnded() throws Exception {
        assertEnded(run("--script", "--", "silent.sh"));
    }

    @Test
    void aScriptsOwnExit10LeavesNoFile() throws Exception {
        assertThat(run("--script", "--", "ten.sh").exit()).isEqualTo(NO_OUTPUT_RC);
        assertThat(fx.out.resolve("no-output")).doesNotExist();
    }

    private JobFixture.Done mutate(String driver) throws Exception {
        JobFixture.write(fx.bin.resolve("driver"), "#!/usr/bin/env bash\necho $$ > \"$CHILD_PID\"\necho \"$MAVEN_ARGS\" > \"$CHILD_PID.args\"\n" + driver);
        fx.bin.resolve("driver").toFile().setExecutable(true);
        env.put("TEMPER_MUTATE_CMD", fx.bin.resolve("driver").toString());

        return run("--mutate-budget", "2", "--mutate-need", "1", "--", "verify");
    }

    @Test
    void aSilentMutateRunIsEnded() throws Exception {
        assertEnded(mutate("sleep 300\n"));
    }

    /// cgroup v2's no-internal-process rule: the driver hands the unit's controllers to its children, which the kernel refuses while any process is left in the unit's own directory.
    @Test
    void theMutateRunsWatcherLeavesTheUnitsRoot_andTheDriversExitIsTheUnits() throws Exception {
        assertThat(mutate("exit 16\n").exit()).isEqualTo(16);
        assertThat(cgroup.resolve("watch/cgroup.procs")).exists();
        assertThat(fx.file("mutate-job.json")).contains("\"cgroup\":\"" + cgroup + "\"");
        assertThat(fx.out.resolve("own-memory.events")).as("the driver copies the figures, not the script").doesNotExist();
        assertNoWatcherLeft();
    }

    @Test
    void aMutateDriverKilledBySignal9ReadsAsKilled() throws Exception {
        assertThat(mutate("kill -9 $$\n").exit()).isEqualTo(137);
    }

    private static final List<String> TIMEOUTS = List.of("-Daether.connector.connectTimeout=10000", "-Daether.connector.requestTimeout=60000");

    @Test
    void everyMavenCallCarriesTheDownloadTimeouts() throws Exception {
        assertThat(run("--bootstrap", "a", "--pom-arg", "help:effective-pom", "--", "verify").exit()).isZero();
        assertThat(fx.calls()).hasSize(3).allSatisfy(call -> assertThat(call).contains(TIMEOUTS));
        assertThat(fx.calls().get(1)).contains("ARGS=help:effective-pom").doesNotContain("maven.repo.local");
    }

    @Test
    void aMutateRunsBuildsCarryTheDownloadTimeouts() throws Exception {
        assertThat(mutate("exit 0\n").exit()).isZero();
        assertThat(Files.readString(root.resolve("child.args"))).contains(TIMEOUTS).contains("maven.repo.local");
    }

    @Test
    void aValueOfTheRepositoryIsNotOverridden() throws Exception {
        var own = Files.createDirectories(root.resolve("own"));

        fx = new JobFixture(own, Map.of("v2/.mvn/maven.config", "-Daether.connector.requestTimeout=5000\n")).mirrored();
        assertThat(run("--", "verify").exit()).isZero();
        assertThat(fx.calls()).singleElement().asString().contains(TIMEOUTS.get(0)).doesNotContain("requestTimeout");
    }
}
