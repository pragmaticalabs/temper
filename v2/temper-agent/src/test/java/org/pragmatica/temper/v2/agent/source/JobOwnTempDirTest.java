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

/// #471: each job has its own temp dir, outside its workspace. Two jobs run `job.sh` at the same time with the environment `UnitArgv.jobEnvironment` gives their temp dirs (made before the run, as `JobSources` makes them); the stub `mvn` starts a
/// real JVM that creates the SAME file name under `java.io.tmpdir` (create-new, so a shared directory fails the second) and holds it until the other job's JVM has created its own. Both jobs end 0 only when no directory is shared. A shared `/tmp`
/// (the pre-#471 environment) fails the second JVM with `FileAlreadyExistsException`. HOME is not touched: the job's `user.home` is the host's.
class JobOwnTempDirTest {
    private static final String STUB_JAVA = """
        import java.nio.file.*;
        public class Stub {
            public static void main(String[] a) throws Exception {
                var tmp = Path.of(System.getProperty("java.io.tmpdir")).resolve(a[0]);
                Files.writeString(tmp, "x", StandardOpenOption.CREATE_NEW);
                var barrier = Path.of(a[1]);
                Files.createFile(barrier.resolve("pid-" + ProcessHandle.current().pid()));
                var until = System.nanoTime() + 10_000_000_000L;
                while (Files.list(barrier).count() < 2 && System.nanoTime() < until) {
                    Thread.sleep(50);
                }
                Files.delete(tmp);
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
        env.put("STUB_JAVA", fx.root.resolve("Stub.java").toString());
        env.put("STUB_NAME", name);
        env.put("STUB_BARRIER", barrier.toString());

        return env;
    }

    @Test
    void twoConcurrentJobsThatWriteTheSameNameUnderTmpdirBothPass(@TempDir Path first, @TempDir Path second, @TempDir Path barrier) throws Exception {
        var a = fixture(first);
        var b = fixture(second);
        var name = "DocExample-" + UUID.randomUUID() + ".class";
        var doneA = CompletableFuture.supplyAsync(() -> call(a, environment(a, barrier, name)));
        var doneB = CompletableFuture.supplyAsync(() -> call(b, environment(b, barrier, name)));

        assertThat(doneA.get().exit()).as(doneA.get().output()).isZero();
        assertThat(doneB.get().exit()).as(doneB.get().output()).isZero();
    }

    private static JobFixture.Done call(JobFixture fx, Map<String, String> env) {
        try {
            return run(fx, env);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
