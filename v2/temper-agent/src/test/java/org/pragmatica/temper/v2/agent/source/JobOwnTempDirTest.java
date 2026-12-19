package org.pragmatica.temper.v2.agent.source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;

import static org.assertj.core.api.Assertions.assertThat;

/// #471, re-scoped by #496 (C-T496): each job has its own temp dir, outside its workspace. Two jobs run `job.sh` at the same time with the environment `UnitArgv.jobEnvironment` gives their temp dirs (made before the run, as `JobSources` makes them); the stub `mvn` is a
/// shell that creates the SAME file name under `$TMPDIR` (create-new, so a shared directory fails the second) and holds it until the other job's shell has created its own. Both jobs end 0 only when no directory is shared. A shared `/tmp`
/// fails the second shell with a noclobber error. No JVM option variable is in the environment (#496): the property is TMPDIR users' only. HOME is not touched.
class JobOwnTempDirTest {
    private static final String STUB_SHELL = """
        #!/usr/bin/env bash
        set -C
        mine="$TMPDIR/$STUB_NAME"
        echo x > "$mine" || exit 1
        : > "$STUB_BARRIER/pid-$$"
        for _ in $(seq 1 200); do
            [ "$(ls "$STUB_BARRIER" | wc -l)" -ge 2 ] && break
            sleep 0.05
        done
        rm "$mine"
        """;

    private static JobFixture fixture(Path root) throws IOException {
        var fx = new JobFixture(root, Map.of()).bundled();

        JobFixture.write(fx.bin.resolve("mvn"), STUB_SHELL);
        fx.bin.resolve("mvn").toFile().setExecutable(true);

        return fx;
    }

    private static JobFixture.Done run(JobFixture fx, Map<String, String> env) throws Exception {
        var bundle = List.of("--bundle", fx.bundle.toString(), "--", "test");
        var prepared = fx.phase("prepare", fx.sha, Map.of(), bundle.toArray(String[]::new));

        return prepared.exit() == 0
               ? fx.phase("run", fx.sha, env, bundle.toArray(String[]::new))
               : prepared;
    }

    /// `<state>/jobs/<id>/tmp`, made the way `JobSources` makes it, before the unit starts.
    private static String tempOf(JobFixture fx) {
        try {
            return Files.createDirectories(fx.root.resolve("jobs/t1/tmp")).toString();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, String> environment(JobFixture fx, Path barrier, String name) {
        var env = new HashMap<String, String>();

        UnitArgv.jobEnvironment(tempOf(fx)).forEach(entry -> env.put(entry.substring(0, entry.indexOf('=')), entry.substring(entry.indexOf('=') + 1)));
        env.put("STUB_NAME", name);
        env.put("STUB_BARRIER", barrier.toString());

        return env;
    }

    @Test
    void twoConcurrentJobsThatWriteTheSameNameUnderTmpdirBothPass(@TempDir Path first, @TempDir Path second, @TempDir Path barrier) throws Exception {
        var a = fixture(first);
        var b = fixture(second);
        var name = "DocExample-" + UUID.randomUUID() + ".tmp";
        var doneA = CompletableFuture.supplyAsync(() -> call(a, environment(a, barrier, name)));
        var doneB = CompletableFuture.supplyAsync(() -> call(b, environment(b, barrier, name)));

        assertThat(doneA.get().exit()).as(doneA.get().output()).isZero();
        assertThat(doneB.get().exit()).as(doneB.get().output()).isZero();
    }

    private static final String STUB_JAVA = """
        #!/bin/sh
        echo "$@"
        """;

    /// #496 (C-T496.am1): `-DargLine` does not reach a fork whose pom sets an explicit argLine, so the job hands surefire a `java` wrapper (`-Djvm=`) that starts every fork with the job's `java.io.tmpdir`. Surefire exports JAVA_HOME to the fork as the wrapper's home, so
    /// the wrapper's home links the rest of the real JDK.
    @Test
    void mavenArgsCarryAJvmWrapperThatStartsEveryForkWithTheJobsTempDir(@TempDir Path root, @TempDir Path home) throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();
        var temp = tempOf(fx);
        var env = forkEnvironment(fx, home);
        var bundle = List.of("--bundle", fx.bundle.toString(), "--", "test");

        assertThat(fx.phase("prepare", fx.sha, Map.of(), bundle.toArray(String[]::new)).exit()).isZero();
        assertThat(fx.phase("run", fx.sha, env, bundle.toArray(String[]::new)).exit()).isZero();

        var wrapper = fx.out.resolve("fork-java/bin/java");

        assertThat(fx.calls()).anyMatch(call -> call.contains("-Djvm=" + wrapper));
        assertThat(wrapper).isExecutable();
        assertThat(run(wrapper, "-version")).isEqualTo("-Djava.io.tmpdir=" + temp + " -version");
        assertThat(fx.out.resolve("fork-java/bin/javac")).isSymbolicLink();
        assertThat(fx.out.resolve("fork-java/lib")).isSymbolicLink();
    }

    @Test
    void withoutATempDirThereIsNoJvmWrapper(@TempDir Path root, @TempDir Path home) throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();
        var env = new HashMap<>(forkEnvironment(fx, home));
        var bundle = List.of("--bundle", fx.bundle.toString(), "--", "test");

        env.put("TMPDIR", "");
        assertThat(fx.phase("prepare", fx.sha, Map.of(), bundle.toArray(String[]::new)).exit()).isZero();
        assertThat(fx.phase("run", fx.sha, env, bundle.toArray(String[]::new)).exit()).isZero();

        assertThat(fx.out.resolve("fork-java")).doesNotExist();
        assertThat(fx.calls()).noneMatch(call -> call.contains("-Djvm="));
    }

    private static Map<String, String> forkEnvironment(JobFixture fx, Path home) throws IOException {
        var java = home.resolve("bin/java");
        var env = new HashMap<String, String>();

        Files.createDirectories(java.getParent());
        JobFixture.write(java, STUB_JAVA);
        java.toFile().setExecutable(true);
        JobFixture.write(home.resolve("bin/javac"), STUB_JAVA);
        Files.createDirectories(home.resolve("lib"));
        UnitArgv.jobEnvironment(tempOf(fx)).forEach(entry -> env.put(entry.substring(0, entry.indexOf('=')), entry.substring(entry.indexOf('=') + 1)));
        env.put("JAVA_HOME", home.toString());

        return env;
    }

    private static String run(Path script, String... args) throws Exception {
        var command = new ArrayList<String>();

        command.add(script.toString());
        command.addAll(List.of(args));

        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        var text = new String(process.getInputStream().readAllBytes()).trim();

        process.waitFor();

        return text;
    }

    private static JobFixture.Done call(JobFixture fx, Map<String, String> env) {
        try {
            return run(fx, env);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
