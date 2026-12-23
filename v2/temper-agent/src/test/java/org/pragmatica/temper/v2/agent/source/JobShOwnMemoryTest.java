package org.pragmatica.temper.v2.agent.source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// #577: a unit that exits 0 is `exited` and its cgroup is removed before `ExecStopPost` runs, so the job copies its own `memory.events`, `memory.peak`
/// and `memory.stat` as its last act on every way out. A copy that failed under exit 0 stays empty (the figure reads as none, never 0: `ExecStopPost` must
/// not put the new empty cgroup's figures there); under another exit it is not left, so `ExecStopPost`, in the run's own cgroup, copies it.
class JobShOwnMemoryTest {
    private static final Map<String, String> FIGURES = Map.of("events", "oom 1\noom_kill 1\n", "peak", "123456789\n", "stat", "anon 4096\n");

    @TempDir
    Path root;

    private JobFixture fx;

    private Map<String, String> unit(String... present) throws IOException {
        fx = new JobFixture(root, Map.of()).mirrored();
        var proc = root.resolve("proc-cgroup");

        Files.writeString(proc, "0::/unit\n");
        Files.createDirectories(root.resolve("cg/unit"));
        for (var figure : present) {
            Files.writeString(root.resolve("cg/unit/memory." + figure), FIGURES.get(figure));
        }
        return new HashMap<>(Map.of("TEMPER_PROC_CGROUP", proc.toString(), "TEMPER_CGROUP_ROOT", root.resolve("cg").toString()));
    }

    private Path copy(String figure) {
        return fx.out.resolve("own-memory." + figure);
    }

    private void assertAllCopied() throws IOException {
        for (var figure : FIGURES.entrySet()) {
            assertThat(copy(figure.getKey())).hasContent(figure.getValue());
        }
    }

    @Test
    void aRunThatExitsZeroLeavesItsOwnFigures() throws Exception {
        var done = run(unit("events", "peak", "stat"));

        assertThat(done.exit()).as(done.output()).isZero();
        assertAllCopied();
    }

    @Test
    void aRunThatExitsNonZeroLeavesItsOwnFigures() throws Exception {
        var env = unit("events", "peak", "stat");

        env.put("STUB_FAIL_ON", "verify");
        var done = run(env);

        assertThat(done.exit()).as(done.output()).isEqualTo(6);
        assertAllCopied();
    }

    @Test
    void aCopyThatFailedUnderExitZeroIsLeftEmpty() throws Exception {
        var done = run(unit("events"));

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(copy("events")).hasContent(FIGURES.get("events"));
        assertThat(copy("peak")).isEmptyFile();
        assertThat(copy("stat")).isEmptyFile();
    }

    @Test
    void aCopyThatFailedUnderAnotherExitIsLeftToTheStopStep() throws Exception {
        var env = unit("events");

        env.put("STUB_FAIL_ON", "verify");
        var done = run(env);

        assertThat(done.exit()).as(done.output()).isEqualTo(6);
        assertThat(copy("events")).exists();
        assertThat(copy("peak")).doesNotExist();
        assertThat(copy("stat")).doesNotExist();
    }

    private JobFixture.Done run(Map<String, String> env) throws IOException, InterruptedException {
        return fx.job(env, "--", "verify");
    }
}
