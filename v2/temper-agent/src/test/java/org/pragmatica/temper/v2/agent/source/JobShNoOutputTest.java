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

/// temper#596: a job that writes nothing, uses no CPU and changes no file is ended by job.sh itself (exit 10) with its process list and stacks in `<out>/no-output`; any one sign of life keeps it. `<out>/no-output-no-test` is there beside it only when no test can have run at that moment.
/// Real processes through the real script, with the watcher's numbers made small; the unit's cgroup is a directory of the test, so `cpu.stat` says what the test writes.
class JobShNoOutputTest {
    private static final int NO_OUTPUT_RC = 10;
    private static final String NO_TEST = "no-output-no-test";
    private static final Duration LIMIT = Duration.ofSeconds(90);
    private static final String LIVES_10_S = "for i in 1 2 3 4 5 6 7 8 9 10; do %s; sleep 1; done\n";

    @TempDir
    Path root;
    private JobFixture fx;
    private Path cgroup;
    private Map<String, String> env;

    @BeforeEach
    void unit() throws IOException {
        fx = new JobFixture(root, Map.of("silent.sh", "echo $$ > \"$CHILD_PID\"\nsleep 300 &\n[ -z \"$JAVA_FILE\" ] || java \"$JAVA_FILE\"\nwait\n", "ten.sh", "exit 10\n")).mirrored();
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
        assertThat(leftovers()).contains("no-output").isSubsetOf("no-output", NO_TEST);
        assertChildGone();
        assertNoWatcherLeft();
    }

    private List<String> leftovers() throws IOException {
        try (var files = Files.list(fx.out)) {
            return files.map(file -> file.getFileName().toString()).filter(name -> name.startsWith("no-output")).toList();
        }
    }

    private void assertNoTestRan() {
        assertThat(fx.out.resolve(NO_TEST)).exists();
    }

    private void assertATestMayHaveRun() {
        assertThat(fx.out.resolve(NO_TEST)).doesNotExist();
    }

    /// A java source file that sleeps in `stuckHere`, after `before`; run as `java '<path>'`. The silence is long enough for the java processes to be up.
    private String sleeper(String name, String pkg, String before) throws IOException {
        var file = Files.createDirectories(root.resolve(pkg.replace('.', '/'))).resolve(name + ".java");

        JobFixture.write(file,
                         (pkg.isEmpty() ? "" : "package " + pkg + ";\n") + "class " + name + " { public static void main(String[] a) throws Exception { " + before + " stuckHere(); } static void stuckHere() throws Exception { Thread.sleep(300_000); } }\n");
        env.put("TEMPER_QUIET_FOR", "12");

        return "java '" + file + "'";
    }

    private void assertChildGone() throws IOException {
        var pid = Long.parseLong(Files.readString(root.resolve("child")).trim());

        assertThat(ProcessHandle.of(pid).filter(ProcessHandle::isAlive)).as("the job's process " + pid).isEmpty();
    }

    private void assertKept(JobFixture.Done done) throws Exception {
        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(leftovers()).isEmpty();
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
        assertATestMayHaveRun();
    }

    @Test
    void aSilentBootstrapIsEnded() throws Exception {
        maven("sleep 300\n");
        assertEnded(run("--bootstrap", "a", "--", "verify"));
        assertThat(fx.out.resolve("bootstrap-exit")).doesNotExist();
        assertNoTestRan();
    }

    @Test
    void aSilentEffectivePomStepRanNoTest() throws Exception {
        maven("sleep 300\n");
        assertEnded(run("--pom-arg", "help:effective-pom", "--", "verify"));
        assertNoTestRan();
    }

    /// A download or a compile that stands still: Maven's own java, nothing below it, and no test in its stacks.
    @Test
    void mavensJavaAloneRanNoTest() throws Exception {
        maven("sleep 300 &\n" + sleeper("Sleeper", "", "") + "\n");
        assertEnded(run("--", "verify"));
        assertNoTestRan();
    }

    @Test
    void aJavaBelowMavensJavaMayBeATest() throws Exception {
        var fork = sleeper("Sleeper", "", "");

        maven("sleep 300 &\n" + sleeper("Parent", "", "new ProcessBuilder(\"" + fork.replace("'", "").replace(" ", "\", \"") + "\").inheritIO().start();") + "\n");
        assertEnded(run("--", "verify"));
        assertATestMayHaveRun();
    }

    @Test
    void aTestInMavensOwnJavaMayHaveRun() throws Exception {
        maven("sleep 300 &\n" + sleeper("Inside", "org.junit.fake", "") + "\n");
        assertEnded(run("--", "verify"));
        assertATestMayHaveRun();
    }

    @Test
    void aJavaWithoutAStackProvesNothing() throws Exception {
        maven("sleep 300 &\n" + sleeper("Sleeper", "", "") + " &\nsleep 4\nkill -STOP $!\nwait\n");
        assertEnded(run("--", "verify"));
        assertThat(fx.file("no-output")).doesNotContain("stuckHere");
        assertATestMayHaveRun();
    }

    @Test
    void aProcessThatIgnoresTheFirstSignalIsEndedToo() throws Exception {
        maven("trap '' TERM\nsleep 300\nsleep 300\n");
        assertEnded(run("--", "verify"));
    }

    @Test
    void aSilentJavaProcessLeavesItsStack() throws Exception {
        maven(sleeper("Sleeper", "", "") + " &\nsleep 300\n");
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
        assertATestMayHaveRun();
    }

    /// The same java alone proves "no test" under Maven; a script can run its tests in any way.
    @Test
    void aScriptsJavaProvesNothing() throws Exception {
        sleeper("Sleeper", "", "");
        env.put("JAVA_FILE", root.resolve("Sleeper.java").toString());
        assertEnded(run("--script", "--", "silent.sh"));
        assertThat(fx.file("no-output")).contains("stuckHere");
        assertATestMayHaveRun();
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
