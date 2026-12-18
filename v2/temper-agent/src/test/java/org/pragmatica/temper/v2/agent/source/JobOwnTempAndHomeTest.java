package org.pragmatica.temper.v2.agent.source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;

import static org.assertj.core.api.Assertions.assertThat;

/// #471: each job has its own temp dir and home under its workspace. Two jobs run `job.sh` at the same time with the environment `UnitArgv.jobEnvironment` gives their workspaces; the stub
/// `mvn` starts a real JVM that creates the SAME file name under `java.io.tmpdir` and under `user.home` (create-new, so a shared directory fails the second), and holds both files until the
/// other job's JVM has created its own. Both jobs end 0 only when no directory is shared. A shared `/tmp` (the pre-#471 environment) fails the second JVM with `FileAlreadyExistsException`.
class JobOwnTempAndHomeTest {
    private static final String STUB_JAVA = """
        import java.nio.file.*;
        public class Stub {
            public static void main(String[] a) throws Exception {
                var tmp = Path.of(System.getProperty("java.io.tmpdir")).resolve(a[0]);
                var home = Path.of(System.getProperty("user.home")).resolve(a[0]);
                Files.writeString(tmp, "x", StandardOpenOption.CREATE_NEW);
                Files.writeString(home, "x", StandardOpenOption.CREATE_NEW);
                var barrier = Path.of(a[1]);
                Files.createFile(barrier.resolve("pid-" + ProcessHandle.current().pid()));
                var until = System.nanoTime() + 10_000_000_000L;
                while (Files.list(barrier).count() < 2 && System.nanoTime() < until) {
                    Thread.sleep(50);
                }
                Files.delete(tmp);
                Files.delete(home);
            }
        }
        """;

    private static JobFixture fixture(Path root) throws IOException {
        var fx = new JobFixture(root, Map.of()).bundled();

        JobFixture.write(root.resolve("Stub.java"), STUB_JAVA);
        JobFixture.write(fx.bin.resolve("mvn"),
                         """
            #!/usr/bin/env bash
            exec java "$STUB_JAVA" "$STUB_NAME" "$STUB_BARRIER"
            """);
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

    private static Map<String, String> environment(JobFixture fx, Path barrier, String name) {
        var env = new HashMap<String, String>();

        UnitArgv.jobEnvironment(fx.ws.toString()).forEach(entry -> env.put(entry.substring(0, entry.indexOf('=')), entry.substring(entry.indexOf('=') + 1)));
        env.put("STUB_JAVA", fx.root.resolve("Stub.java").toString());
        env.put("STUB_NAME", name);
        env.put("STUB_BARRIER", barrier.toString());

        return env;
    }

    @Test
    void twoConcurrentJobsThatWriteTheSameNameUnderTmpdirAndHomeBothPass(@TempDir Path first, @TempDir Path second, @TempDir Path barrier) throws Exception {
        var a = fixture(first);
        var b = fixture(second);
        var name = "DocExample-" + UUID.randomUUID() + ".class";
        var doneA = CompletableFuture.supplyAsync(() -> call(a, environment(a, barrier, name)));
        var doneB = CompletableFuture.supplyAsync(() -> call(b, environment(b, barrier, name)));

        assertThat(doneA.get().exit()).as(doneA.get().output()).isZero();
        assertThat(doneB.get().exit()).as(doneB.get().output()).isZero();
    }

    @Test
    void jobShCreatesTheTempDirAndHomeBeforeTheFirstMvn(@TempDir Path root) throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();
        var done = fx.job("--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.ws.resolve(".tmp")).isDirectory();
        assertThat(fx.ws.resolve(".home")).isDirectory();
    }

    @Test
    void aFileUnderTheJobsScratchDirsIsNoChangeOfTheTree(@TempDir Path root) throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();
        var done = fx.job(Map.of("STUB_SCRATCH", "1"), "--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.file("tree-changed")).isEqualTo("false\n");
    }

    private static JobFixture.Done call(JobFixture fx, Map<String, String> env) {
        try {
            return run(fx, env);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
