package org.pragmatica.temper.v2.agent.source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// #330: a stock host with no `mvn` (bigboy had no system Maven: the build died with `mvn: command not found` in a log, exit 5). The run phase resolves every command it calls BEFORE any
/// stage: a missing one is exit 7 and <out>/toolchain-missing names it; no stage (config-check, mutate, effective POM, runs) starts. The commands are the toolchain definition's
/// whole list, both classes (provisioned and essential): one arm per command, so dropping any of them from job.sh's preflight, or from the definition, is red.
class ToolchainPreflightTest {
    /// What the fixture's stub `mvn` and `git` themselves call.
    private static final List<String> STUBS = List.of("env", "bash", "wc", "touch", "cat");

    /// The steps `prepare` traces: the only ones a run that ended at the preflight may have in its trace.
    private static final Set<String> PREPARE_STEPS = Set.of("unbundle", "fetch", "worktree", "verify");

    @TempDir
    Path root;

    static Stream<String> commands() throws IOException {
        return ToolchainCommands.all().stream();
    }

    /// The commands the fixture supplies itself: its stub `mvn`, and a stub `java`. The host's own copy of either is never linked (a host with `/usr/bin/mvn`, the GitHub runner, must not change the PATH).
    private static final List<String> FIXTURE_TOOLS = List.of("mvn", "java");

    /// A PATH directory holding links to the host's real tools (the definition's list and the stubs' own), except the ones named in `leaveOut` and the fixture's own tools, which are the fixture's alone.
    private Map<String, String> pathWithout(JobFixture fx, String... leaveOut) throws Exception {
        var dir = Files.createDirectories(root.resolve("path"));
        var omitted = List.of(leaveOut);

        for (var name : Stream.concat(ToolchainCommands.all().stream(), STUBS.stream()).toList()) {
            if (omitted.contains(name) || FIXTURE_TOOLS.contains(name)) {
                continue;
            }
            for (var where : List.of("/usr/bin/", "/bin/", "/usr/local/bin/")) {
                if (Files.isExecutable(Path.of(where + name)) && !Files.exists(dir.resolve(name))) {
                    Files.createSymbolicLink(dir.resolve(name), Path.of(where + name));
                }
            }
        }
        if (!omitted.contains("mvn")) {
            Files.createSymbolicLink(dir.resolve("mvn"), fx.bin.resolve("mvn"));
        }
        if (!omitted.contains("java")) {
            var java = Files.writeString(root.resolve("java-stub"), "#!/bin/sh\nexit 0\n");

            java.toFile().setExecutable(true);
            Files.createSymbolicLink(dir.resolve("java"), java);
        }

        return Map.of("PATH", dir.toString());
    }

    @Test
    void theFakePathHoldsTheFixturesMvnAndJavaNeverTheHosts() throws Exception {
        var fx = new JobFixture(root, Map.of());
        var path = pathWithout(fx).get("PATH");

        assertThat(path).as("one directory, no host entries").isEqualTo(root.resolve("path").toString());
        assertThat(Files.readSymbolicLink(Path.of(path, "mvn"))).isEqualTo(fx.bin.resolve("mvn"));
        assertThat(Files.readSymbolicLink(Path.of(path, "java"))).isEqualTo(root.resolve("java-stub"));
    }

    /// The agent's two steps with a toolchain gap in the second: `prepare` on the full PATH (it is not the phase under test, and runs git), `run` on the PATH without `leaveOut`.
    private JobFixture.Done runWithout(JobFixture fx, Map<String, String> env, List<String> leaveOut, String... extra) throws Exception {
        var prepared = fx.phase("prepare", fx.sha, Map.of(), extra);

        assertThat(prepared.exit()).as(prepared.output()).isZero();

        var path = pathWithout(fx, leaveOut.toArray(String[]::new));
        var both = new java.util.HashMap<>(env);

        both.putAll(path);

        return fx.phase("run", fx.sha, both, extra);
    }

    /// Nothing of any stage happened: not a step in the trace beyond prepare's, no mvn call, no stage output file.
    private void assertNoStageStarted(JobFixture fx) throws IOException {
        assertThat(fx.file("trace").lines().filter(s -> !PREPARE_STEPS.contains(s)).toList()).as("steps traced after prepare").isEmpty();
        assertThat(fx.calls()).isEmpty();
        for (var stageFile : List.of("refused", "pom-exit", "mutate-job.json", "tree-changed", "runs/1/exit")) {
            assertThat(fx.out.resolve(stageFile)).as(stageFile).doesNotExist();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("commands")
    void aHostMissingAnyCommandOfTheDefinitionEndsTheRunPhaseAtExit7NamingIt(String command) throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = runWithout(fx, Map.of(), List.of(command), "--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).as(done.output()).isEqualTo(7);
        assertThat(fx.file("toolchain-missing")).isEqualTo(command + "\n");
        assertNoStageStarted(fx);
    }

    @Test
    void everyMissingCommandIsNamedOnePerLine() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = runWithout(fx, Map.of(), List.of("mvn", "java"), "--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).as(done.output()).isEqualTo(7);
        assertThat(fx.file("toolchain-missing")).isEqualTo("mvn\njava\n");
    }

    @Test
    void aHostWithTheWholeToolchainRunsAsBefore() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job(pathWithout(fx), "--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.file("toolchain-missing")).isEmpty();
    }

    @Test
    void thePreflightPrecedesTheGate() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = runWithout(fx, Map.of(), List.of("mvn"), "--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).as(done.output()).isEqualTo(7);
        assertNoStageStarted(fx);
    }

    @Test
    void thePreflightPrecedesTheConfigCheckRefusal() throws Exception {
        var fx = new JobFixture(root, Map.of(".mvn/maven.config", "-Dmaven.repo.local=elsewhere\n")).bundled();

        var done = runWithout(fx, Map.of(), List.of("mvn"), "--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).as("exit 3 would mean the config-check ran first: " + done.output()).isEqualTo(7);
        assertNoStageStarted(fx);
    }

    @Test
    void thePreflightPrecedesTheEffectivePomStepAndTheRuns() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = runWithout(fx, Map.of(), List.of("mvn"), "--bundle", fx.bundle.toString(), "--pom-arg", "help:effective-pom", "--pom-arg", "-Doutput=" + root.resolve("eff.xml"),
                              "--runs", "2", "--", "test");

        assertThat(done.exit()).as(done.output()).isEqualTo(7);
        assertNoStageStarted(fx);
        assertThat(root.resolve("eff.xml")).doesNotExist();
    }

    @Test
    void thePreflightPrecedesTheMutateDriver() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();
        var driver = Files.writeString(root.resolve("driver.sh"), "#!/bin/sh\n: > \"" + root.resolve("driver.ran") + "\"\n");
        var proc = Files.writeString(root.resolve("proc-cgroup"), "0::/user.slice/temper-job-x.service\n");

        driver.toFile().setExecutable(true);

        var done = runWithout(fx, Map.of("TEMPER_MUTATE_CMD", driver.toString(), "TEMPER_PROC_CGROUP", proc.toString(), "TEMPER_CGROUP_ROOT", root.toString()), List.of("mvn"),
                              "--bundle", fx.bundle.toString(), "--mutate-budget", "1000", "--mutate-need", "100", "--", "verify");

        assertThat(done.exit()).as("the driver would have run first: " + done.output()).isEqualTo(7);
        assertThat(root.resolve("driver.ran")).doesNotExist();
        assertNoStageStarted(fx);
    }

    /// #550: exit 7 with no `script.log` is job.sh's, so the agent names the missing command.
    @Test
    void thePreflightPrecedesTheScript() throws Exception {
        var fx = new JobFixture(root, Map.of("run.sh", ": > \"$RAN\"\n")).bundled();

        var done = runWithout(fx, Map.of("RAN", root.resolve("script.ran").toString()), List.of("mvn"), "--bundle", fx.bundle.toString(), "--script", "--", "run.sh");

        assertThat(done.exit()).as(done.output()).isEqualTo(7);
        assertThat(root.resolve("script.ran")).doesNotExist();
        assertThat(fx.out.resolve("script.log")).doesNotExist();
        assertNoStageStarted(fx);
    }
}
